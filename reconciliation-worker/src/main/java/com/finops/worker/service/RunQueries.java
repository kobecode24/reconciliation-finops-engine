package com.finops.worker.service;

import com.finops.worker.domain.enums.GroupStatus;
import com.finops.worker.matching.MatchRule;
import com.finops.worker.matching.Side;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/** Read models for the screens and reports. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RunQueries {

    private static final String RUN = """
            SELECT r.id, r.name, r.account_id, a.name AS account_name, r.batch_id, r.period_from, r.period_to,
                   r.rule_version, r.status, r.error_message, r.created_by, r.created_at, r.completed_at,
                   r.signed_off_by, r.signed_off_at, r.sign_off_note, r.report_sha256,
                   coalesce(g.matched, 0) AS matched, coalesce(g.discrepancies, 0) AS discrepancies,
                   coalesce(g.pending, 0) AS pending,
                   (SELECT count(*) FROM breaks b WHERE b.run_id = r.id AND b.status = 'OPEN') AS open
            FROM reconciliation_runs r
            LEFT JOIN accounts a ON a.id = r.account_id
            LEFT JOIN LATERAL (
                SELECT count(m.transaction_id) FILTER (WHERE g.status IN ('CONFIRMED', 'UNMATCH_PROPOSED') AND NOT g.discrepancy) AS matched,
                       count(DISTINCT g.id) FILTER (WHERE g.discrepancy AND g.status IN ('PROPOSED', 'CONFIRMED', 'UNMATCH_PROPOSED')) AS discrepancies,
                       count(DISTINCT g.id) FILTER (WHERE g.status IN ('PROPOSED', 'UNMATCH_PROPOSED')) AS pending
                FROM match_groups g JOIN match_group_members m ON m.group_id = g.id WHERE g.run_id = r.id
            ) g ON true
            """;

    private static final String GROUP = """
            SELECT g.id, g.run_id, r.name AS run_name, r.signed_off_at IS NOT NULL AS locked, g.rule, g.status,
                   g.residual, g.currency, g.discrepancy, g.confidence, g.reason, g.model, g.proposed_by, g.decided_by,
                   g.decided_at, g.decision_note, g.created_at
            FROM match_groups g JOIN reconciliation_runs r ON r.id = g.run_id
            """;

    private final JdbcClient jdbc;

    public Page<RunView> runs(UUID accountId, Pageable page) {
        String where = accountId == null ? "" : " WHERE r.account_id = :account";
        List<RunView> content = with(jdbc.sql(RUN + where + " ORDER BY r.created_at DESC, r.id LIMIT :limit OFFSET :offset"), accountId)
                .param("limit", page.getPageSize()).param("offset", page.getOffset())
                .query(RunView.class).list();
        long total = with(jdbc.sql("SELECT count(*) FROM reconciliation_runs r" + where), accountId)
                .query(Long.class).single();
        return new PageImpl<>(content, page, total);
    }

    private static JdbcClient.StatementSpec with(JdbcClient.StatementSpec sql, UUID accountId) {
        return accountId == null ? sql : sql.param("account", accountId);
    }

    public RunView run(UUID id) {
        return jdbc.sql(RUN + " WHERE r.id = :id").param("id", id).query(RunView.class).optional()
                .orElseThrow(() -> new NotFoundException("Run"));
    }

    /** The files whose items the run looked at. */
    public List<StatementView> statements(UUID runId) {
        return jdbc.sql("""
                        SELECT DISTINCT b.id, b.file_name, b.side, b.total_records, b.opening_balance, b.closing_balance, b.created_at
                        FROM reconciliation_batches b JOIN transactions t ON t.batch_id = b.id
                        WHERE t.row_id IN (
                            SELECT m.transaction_id FROM match_group_members m JOIN match_groups g ON g.id = m.group_id
                            WHERE g.run_id = :run
                            UNION SELECT k.transaction_id FROM breaks k WHERE k.run_id = :run)
                        ORDER BY b.created_at""")
                .param("run", runId).query(StatementView.class).list();
    }

    public Page<GroupView> groups(UUID runId, Collection<GroupStatus> statuses, Pageable page) {
        List<String> names = statuses.stream().filter(Objects::nonNull).map(Enum::name).toList(); // "status=," gives nulls
        return names.isEmpty()
                ? groups("WHERE g.run_id = :run", "g.created_at, g.id", Map.of("run", runId), page)
                : groups("WHERE g.run_id = :run AND g.status IN (:statuses)", "g.created_at, g.id",
                        Map.of("run", runId, "statuses", names), page);
    }

    /**
     * Everything that waits for a decision, the most doubtful first.
     *
     * @param runId null for all runs
     */
    public Page<GroupView> pending(UUID runId, Pageable page) {
        String where = "WHERE g.status IN ('PROPOSED', 'UNMATCH_PROPOSED')" + (runId == null ? "" : " AND g.run_id = :run");
        return groups(where, "g.confidence, g.created_at, g.id", runId == null ? Map.of() : Map.of("run", runId), page);
    }

    public GroupView group(UUID id) {
        return withMembers(jdbc.sql(GROUP + "WHERE g.id = :id").param("id", id).query(GroupRow.class).list())
                .stream().findFirst().orElseThrow(() -> new NotFoundException("Match"));
    }

    private Page<GroupView> groups(String where, String order, Map<String, ?> params, Pageable page) {
        List<GroupRow> rows = jdbc.sql(GROUP + where + " ORDER BY " + order + " LIMIT :limit OFFSET :offset")
                .params(params).param("limit", page.getPageSize()).param("offset", page.getOffset())
                .query(GroupRow.class).list();
        long total = jdbc.sql("SELECT count(*) FROM match_groups g " + where).params(params)
                .query(Long.class).single();
        return new PageImpl<>(withMembers(rows), page, total);
    }

    private List<GroupView> withMembers(List<GroupRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<MemberView>> members = jdbc.sql("""
                        SELECT m.group_id, t.row_id AS id, t.logical_transaction_id, t.side, t.transaction_ref AS reference,
                               t.amount, t.currency, t.transaction_date AS date, t.counterparty, t.description,
                               b.file_name, t.uploaded_by
                        FROM match_group_members m JOIN transactions t ON t.row_id = m.transaction_id
                        JOIN reconciliation_batches b ON b.id = t.batch_id
                        WHERE m.group_id IN (:groups) ORDER BY t.side, t.transaction_date, t.row_id""")
                .param("groups", rows.stream().map(GroupRow::id).toList())
                .query(MemberView.class).list().stream()
                .collect(Collectors.groupingBy(MemberView::groupId));
        return rows.stream().map(row -> new GroupView(row, members.getOrDefault(row.id(), List.of()))).toList();
    }

    public Page<BreakView> breaks(BreakFilter filter, Pageable page) {
        // Only the filters in use: with "x IS NULL OR ..." PostgreSQL would plan the query anew every time
        List<String> conditions = new ArrayList<>(List.of("k.status = :status"));
        Map<String, Object> params = new HashMap<>(Map.of("status", filter.status()));
        if (filter.runId() != null) {
            conditions.add("k.run_id = :runId");
            params.put("runId", filter.runId());
        }
        if (filter.accountId() != null) {
            conditions.add("k.transaction_id IN (SELECT row_id FROM transactions JOIN reconciliation_batches f ON f.id = batch_id "
                    + "WHERE f.account_id = :accountId)");
            params.put("accountId", filter.accountId());
        }
        if (filter.assignee() != null) {
            conditions.add("k.assignee = :assignee");
            params.put("assignee", filter.assignee());
        }
        if (filter.reason() != null) {
            conditions.add("k.reason = :reason");
            params.put("reason", filter.reason());
        }
        if (filter.overdue()) {
            conditions.add("k.due_date < current_date");
        }
        String where = " WHERE " + String.join(" AND ", conditions);
        List<BreakView> content = jdbc.sql(BREAK_COLUMNS + """
                        FROM breaks k JOIN transactions t ON t.row_id = k.transaction_id
                        JOIN reconciliation_runs r ON r.id = k.run_id
                        """ + where + " ORDER BY k.due_date, abs(t.amount) DESC, k.id LIMIT :limit OFFSET :offset")
                .params(params).param("limit", page.getPageSize()).param("offset", page.getOffset())
                .query(BreakView.class).list();
        long total = jdbc.sql("SELECT count(*) FROM breaks k" + where).params(params).query(Long.class).single();
        return new PageImpl<>(content, page, total);
    }

    private static final String BREAK_COLUMNS = """
            SELECT k.id, k.run_id, r.name AS run_name, r.signed_off_at IS NOT NULL AS locked, k.transaction_id,
                   t.logical_transaction_id, t.side, t.transaction_ref AS reference, t.amount, t.currency,
                   t.transaction_date AS date, t.counterparty, t.description, t.match_status, k.reason, k.status,
                   k.assignee, k.due_date, k.created_at, k.closed_by, k.closed_at, k.close_note,
                   (current_date - t.transaction_date) AS age_days,
                   (SELECT count(*) FROM break_comments c WHERE c.break_id = k.id) AS comments
            """;

    public record BreakFilter(String status, UUID runId, UUID accountId, String assignee, String reason, boolean overdue) {
    }

    /** @param matched matched transactions; {@code discrepancies} and {@code pending} count groups */
    public record RunView(UUID id, String name, UUID accountId, String accountName, UUID batchId, LocalDate periodFrom,
                          LocalDate periodTo, int ruleVersion, String status, String errorMessage, String createdBy,
                          Instant createdAt, Instant completedAt, String signedOffBy, Instant signedOffAt,
                          String signOffNote, String reportSha256, int matched, int discrepancies, int pending, int open) {
    }

    public record StatementView(UUID id, String fileName, Side side, Integer totalRecords, BigDecimal openingBalance,
                                BigDecimal closingBalance, Instant createdAt) {
    }

    /** @param locked the run is signed off, so the match cannot be changed any more */
    record GroupRow(UUID id, UUID runId, String runName, boolean locked, MatchRule rule, GroupStatus status,
                    BigDecimal residual, String currency, boolean discrepancy, int confidence, String reason,
                    String model, String proposedBy, String decidedBy, Instant decidedAt, String decisionNote,
                    Instant createdAt) {
    }

    public record GroupView(@JsonUnwrapped GroupRow match, List<MemberView> members) {
    }

    public record MemberView(UUID groupId, UUID id, UUID logicalTransactionId, Side side, String reference,
                             BigDecimal amount, String currency, LocalDate date, String counterparty,
                             String description, String fileName, String uploadedBy) {
    }

    public record BreakView(UUID id, UUID runId, String runName, boolean locked, UUID transactionId,
                            UUID logicalTransactionId, Side side, String reference, BigDecimal amount, String currency,
                            LocalDate date, String counterparty, String description, String matchStatus, String reason,
                            String status, String assignee, LocalDate dueDate, Instant createdAt, String closedBy,
                            Instant closedAt, String closeNote, int ageDays, int comments) {
    }
}
