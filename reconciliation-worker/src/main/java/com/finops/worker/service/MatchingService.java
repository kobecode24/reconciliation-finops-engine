package com.finops.worker.service;

import com.finops.worker.domain.TimeOrderedId;
import com.finops.worker.domain.entity.MatchGroup;
import com.finops.worker.domain.entity.ReconciliationRun;
import com.finops.worker.domain.enums.GroupStatus;
import com.finops.worker.domain.enums.RunStatus;
import com.finops.worker.domain.repository.RunRepository;
import com.finops.worker.matching.BreakReason;
import com.finops.worker.matching.Item;
import com.finops.worker.matching.ItemReader;
import com.finops.worker.matching.MatchResult;
import com.finops.worker.matching.MatchRule;
import com.finops.worker.matching.Matcher;
import com.finops.worker.matching.RuleSet;
import com.finops.worker.matching.Side;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Runs the {@link Matcher} on the open transactions of a run. */
@Slf4j
@Service
@RequiredArgsConstructor
public class MatchingService {

    private static final String ITEM_COLUMNS = """
            SELECT t.row_id, t.side, t.amount, t.currency, t.transaction_date, t.transaction_ref,
                   t.counterparty, t.description
            FROM transactions t
            """;
    /**
     * Long texts need more memory than everything else in a transaction. Java keeps a text with one byte
     * for each character, but with two if a single one of them is not Latin, for example Greek or Chinese.
     */
    private static final String SIZE = """
            SELECT count(*) AS items,
                   coalesce(sum(length(x.text) * CASE WHEN x.text ~ '[^\\u0001-\\u00ff]' THEN 2 ELSE 1 END), 0) AS text_bytes
            FROM transactions t
            CROSS JOIN LATERAL (SELECT concat(t.transaction_ref, t.counterparty, t.description) AS text) x
            """;

    private final RunRepository runs;
    private final MatchStore store;
    private final FxRateService rates;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final BusinessMetrics metrics;
    private final ItemBudget budget;

    public void match(UUID runId) {
        ReconciliationRun run = runs.findById(runId).orElseThrow(() -> new NotFoundException("Run"));
        if (run.getStatus() != RunStatus.MATCHING || hasResults(runId)) {
            return; // the attempt before was committed but not reported
        }
        ItemBudget.Size size = openItems(run, SIZE).query(ItemBudget.Size.class).single();
        budget.with(size, Duration.ofMinutes(30), () -> {
            match(run);
            return null;
        });
    }

    private void match(ReconciliationRun run) {
        UUID runId = run.getId();
        Found found = find(run);
        transaction.executeWithoutResult(status -> {
            openItems(run, "INSERT INTO run_files (run_id, batch_id) SELECT DISTINCT :run::uuid, t.batch_id FROM transactions t ")
                    .param("run", runId).update();
            save(runId, found);
        });
        metrics.matched(found.groups());
        metrics.unmatched(found.open().values());
        log.info("Run {}: {} items, {} matches, {} open", runId, found.items(), found.groups().size(), found.open().size());
    }

    /** Only the ids of the items: the items themselves need most of the memory, and saving needs some, too. */
    private record Found(int items, Map<MatchGroup, List<UUID>> groups, Map<UUID, BreakReason> open) {
    }

    private Found find(ReconciliationRun run) {
        List<Item> items = openItems(run, ITEM_COLUMNS).query(items()).list();
        MatchResult result = Matcher.match(items, run.getRules(), rates);
        return new Found(items.size(), groups(run.getId(), result), result.open());
    }

    /** What the rules would have done in a finished run. Changes nothing. */
    public Preview preview(UUID runId, RuleSet rules) {
        ReconciliationRun run = runs.findById(runId).orElseThrow(() -> new NotFoundException("Run"));
        // Everything the rules decided in that run, without what people and the model did later
        String all = """
                        WHERE t.row_id IN (
                            SELECT m.transaction_id FROM match_group_members m JOIN match_groups g ON g.id = m.group_id
                            WHERE g.run_id = :run
                            UNION SELECT b.transaction_id FROM breaks b WHERE b.run_id = :run)
                          AND t.system_to = '9999-12-31T23:59:59Z'""";
        ItemBudget.Size size = jdbc.sql(SIZE + all).param("run", runId).query(ItemBudget.Size.class).single();
        return budget.with(size, Duration.ofSeconds(10), () -> {
            List<Item> items = jdbc.sql(ITEM_COLUMNS + all).param("run", runId).query(items()).list();
            return new Preview(items.size(),
                    Summary.of(Matcher.match(items, run.getRules(), rates)),
                    Summary.of(Matcher.match(items, rules, rates)));
        });
    }

    /**
     * All open items of the account up to the end of the period, not only those of the period: what
     * was left over before is carried forward this way.
     */
    private JdbcClient.StatementSpec openItems(ReconciliationRun run, String select) {
        String open = " AND t.match_status = 'UNMATCHED' AND t.system_to = '9999-12-31T23:59:59Z'";
        if (run.getBatchId() != null) {
            return jdbc.sql(select + "WHERE t.batch_id = :batch" + open).param("batch", run.getBatchId());
        }
        // Items a person has settled are not offered again
        return jdbc.sql(select + """
                        JOIN reconciliation_batches b ON b.id = t.batch_id
                        WHERE b.account_id = :account AND b.status = 'IMPORTED' AND t.transaction_date <= :to
                          AND NOT EXISTS (SELECT 1 FROM breaks k WHERE k.transaction_id = t.row_id AND k.status = 'CLOSED')
                        """ + open)
                .param("account", run.getAccountId())
                .param("to", run.getPeriodTo());
    }

    private boolean hasResults(UUID runId) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM match_groups WHERE run_id = :run)
                            OR EXISTS (SELECT 1 FROM breaks WHERE run_id = :run)""")
                .param("run", runId).query(Boolean.class).single();
    }

    private static Map<MatchGroup, List<UUID>> groups(UUID runId, MatchResult result) {
        Map<MatchGroup, List<UUID>> groups = new LinkedHashMap<>();
        for (MatchResult.Group group : result.groups()) {
            groups.put(MatchGroup.builder()
                    .id(TimeOrderedId.next())
                    .runId(runId)
                    .rule(group.rule())
                    .status(group.discrepancy() ? GroupStatus.PROPOSED : GroupStatus.CONFIRMED)
                    .residual(group.residual())
                    .currency(group.currency())
                    .discrepancy(group.discrepancy())
                    .confidence(group.rule().confidence())
                    .reason(group.discrepancy() ? "Same reference, but the amounts differ" : null)
                    .build(), Stream.concat(group.bank().stream(), group.erp().stream()).map(Item::id).toList());
        }
        return groups;
    }

    private void save(UUID runId, Found found) {
        store.insert(found.groups());
        store.closeBreaksAsMatched(found.groups().entrySet().stream()
                .filter(group -> group.getKey().getStatus() == GroupStatus.CONFIRMED)
                .flatMap(group -> group.getValue().stream()).toList(), EventPublisher.SYSTEM);
        store.openBreaks(runId, found.open());
    }

    private static RowMapper<Item> items() {
        ItemReader reader = new ItemReader();
        return (rs, row) -> reader.item(rs.getObject("row_id", UUID.class), Side.valueOf(rs.getString("side")),
                rs.getBigDecimal("amount"), rs.getString("currency"), rs.getObject("transaction_date", LocalDate.class),
                rs.getString("transaction_ref"), rs.getString("counterparty"), rs.getString("description"));
    }

    public record Preview(int items, Summary before, Summary after) {
    }

    /**
     * @param matched items that are matched without a question
     * @param largestResidual the largest difference that was accepted, in the currency of its items
     */
    public record Summary(int matched, int discrepancies, int open, Map<MatchRule, Long> groupsByRule,
                          Map<BreakReason, Long> openByReason, BigDecimal largestResidual) {

        static Summary of(MatchResult result) {
            List<MatchResult.Group> accepted = result.groups().stream().filter(group -> !group.discrepancy()).toList();
            return new Summary(
                    accepted.stream().mapToInt(group -> group.bank().size() + group.erp().size()).sum(),
                    result.groups().size() - accepted.size(),
                    result.open().size(),
                    accepted.stream().collect(Collectors.groupingBy(MatchResult.Group::rule, TreeMap::new, Collectors.counting())),
                    result.open().values().stream().collect(Collectors.groupingBy(r -> r, TreeMap::new, Collectors.counting())),
                    accepted.stream().map(group -> group.residual().abs()).max(BigDecimal::compareTo).orElse(BigDecimal.ZERO));
        }
    }
}
