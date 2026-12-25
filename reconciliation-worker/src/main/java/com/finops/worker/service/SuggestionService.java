package com.finops.worker.service;

import com.finops.worker.ai.HiddenOrders;
import com.finops.worker.ai.MatchAssistant;
import com.finops.worker.ai.PastDecision;
import com.finops.worker.ai.PastDecisions;
import com.finops.worker.ai.Precedent;
import com.finops.worker.ai.Suggestion;
import com.finops.worker.domain.TimeOrderedId;
import com.finops.worker.domain.entity.MatchGroup;
import com.finops.worker.domain.enums.GroupStatus;
import com.finops.worker.matching.Candidates;
import com.finops.worker.matching.Item;
import com.finops.worker.matching.MatchRule;
import com.finops.worker.matching.Side;
import com.finops.worker.service.EventPublisher.Action;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Asks the language model about the open items of a run. Its answers become proposals; a person
 * decides on every one of them. An item without a sure answer stays open, which is always correct.
 */
@Slf4j
@Service
public class SuggestionService {

    /** On the test set the right partner is among the first eight; more only cost time. */
    private static final int CANDIDATES = 8;

    private final Optional<MatchAssistant> assistant;
    private final Optional<PastDecisions> pastDecisions;
    private final AnswerCache cache;
    private final JdbcClient jdbc;
    private final MatchStore store;
    private final EventPublisher events;
    private final TransactionTemplate transaction;
    private final MeterRegistry metrics;
    private final int maxItems;
    private final BigDecimal minAmount;
    private final String model;

    public SuggestionService(Optional<MatchAssistant> assistant, Optional<PastDecisions> pastDecisions,
                             AnswerCache cache, JdbcClient jdbc, MatchStore store, EventPublisher events,
                             TransactionTemplate transaction, MeterRegistry metrics,
                             @Value("${reconciliation.ai.max-items-per-run}") int maxItems,
                             @Value("${reconciliation.ai.min-materiality-amount}") BigDecimal minAmount,
                             @Value("${spring.ai.ollama.chat.model}") String model) {
        this.assistant = assistant;
        this.pastDecisions = pastDecisions;
        this.cache = cache;
        this.jdbc = jdbc;
        this.store = store;
        this.events = events;
        this.transaction = transaction;
        this.metrics = metrics;
        this.maxItems = maxItems;
        this.minAmount = minAmount;
        this.model = model;
    }

    public void suggest(UUID runId) {
        if (assistant.isEmpty()) {
            return;
        }
        List<Item> open = openItems(runId);
        List<Item> questions = open.stream()
                .filter(item -> item.side() == Side.BANK && item.amount().abs().compareTo(minAmount) >= 0)
                // Equal payments in the order of their references: ids are random, and the result must be the same every time
                .sorted(Comparator.comparing((Item item) -> item.amount().abs()).reversed().thenComparing(Item::date)
                        .thenComparing(item -> String.valueOf(item.reference())).thenComparing(Item::id))
                .limit(maxItems).toList();
        List<Item> ledger = new ArrayList<>(open.stream().filter(item -> item.side() == Side.ERP).toList());

        for (Item bank : questions) {
            Optional<Suggestion> suggestion;
            try {
                suggestion = ask(bank, ledger);
            } catch (DataAccessException | TransactionException e) {
                throw e; // the database is away, not the model, so this step is tried again
            } catch (RuntimeException e) {
                // It would fail for the other items too
                count("unreachable");
                log.warn("The model cannot be reached, run {} goes on without it: {}", runId, e.getMessage());
                return;
            }
            suggestion.ifPresent(answer -> {
                try {
                    transaction.executeWithoutResult(status -> propose(runId, bank, answer));
                    ledger.remove(answer.candidate());
                } catch (OptimisticLockingFailureException e) {
                    // The model needs seconds. In the meantime a person can have matched one of the two
                    count("outdated");
                    log.info("Item {} or its suggested partner was matched in the meantime", bank.id());
                }
            });
        }
    }

    private Optional<Suggestion> ask(Item bank, List<Item> ledger) {
        List<PastDecision> past = pastDecisions.orElseThrow().about(bank.name());
        Set<UUID> rejected = rejectedPartners(bank.id());
        List<Item> candidates = Candidates.closest(bank,
                ledger.stream().filter(item -> !rejected.contains(item.id())).toList(),
                past.stream().filter(PastDecision::confirmed).map(PastDecision::ledgerName).toList(), CANDIDATES);
        if (candidates.isEmpty()) {
            count("no_candidates");
            return Optional.empty();
        }
        Optional<Suggestion> precedent = Precedent.find(candidates, past);
        if (precedent.isPresent()) {
            count("known");
            return precedent;
        }
        if (HiddenOrders.suspected(bank, candidates)) {
            count("suspicious");
            log.warn("The text of item {} looks like an order to the model, so it is not asked", bank.id());
            return Optional.empty();
        }
        String question = MatchAssistant.question(bank, candidates, past);
        Optional<Suggestion> shortForm = assistant.orElseThrow().shortForm(question, candidates);
        if (shortForm.isPresent()) {
            count("short_form");
            return shortForm;
        }
        String everything = assistant.orElseThrow().instructions() + question;
        Optional<AnswerCache.Answer> known = cache.find(everything, model).filter(answer -> answer.isAbout(candidates));
        if (known.isPresent()) {
            count("cached");
            return known.get().suggestion(candidates, model);
        }
        Timer.Sample time = Timer.start(metrics);
        Optional<Suggestion> answer = assistant.orElseThrow().suggest(question, candidates);
        time.stop(metrics.timer("finops.ai.answer", "model", model));
        cache.store(everything, model, answer);
        count(answer.isPresent() ? "suggested" : "none");
        return answer;
    }

    private void count(String result) {
        metrics.counter("finops.ai.questions", "result", result).increment();
    }

    /** What a person refused once must not come back in the next run. */
    private Set<UUID> rejectedPartners(UUID bankId) {
        return jdbc.sql("""
                        SELECT other.transaction_id FROM match_group_members this
                        JOIN match_groups g ON g.id = this.group_id AND g.status IN ('REJECTED', 'UNMATCHED')
                        JOIN match_group_members other ON other.group_id = g.id
                        WHERE this.transaction_id = :bank AND other.transaction_id <> :bank""")
                .param("bank", bankId).query(UUID.class).set();
    }

    private void propose(UUID runId, Item bank, Suggestion suggestion) {
        Item erp = suggestion.candidate();
        MatchGroup group = MatchGroup.builder()
                .id(TimeOrderedId.next())
                .runId(runId)
                .rule(MatchRule.AI)
                .status(GroupStatus.PROPOSED)
                .residual(bank.amount().subtract(erp.amount()))
                .currency(bank.currency())
                .confidence(suggestion.confidence())
                .reason(suggestion.reason())
                .model(suggestion.model())
                .build();
        store.insert(Map.of(group, List.of(bank.id(), erp.id())));
        events.audit("MATCH_SUGGESTED", Action.CREATE, "MatchGroup", group.getId(), EventPublisher.SYSTEM, null,
                Map.of("source", suggestion.model() == null ? "earlier decisions" : suggestion.model(), "confidence", group.getConfidence(), "transactions", List.of(bank.id(), erp.id())));
    }

    private List<Item> openItems(UUID runId) {
        return jdbc.sql("""
                        SELECT t.row_id, t.side, t.amount, t.currency, t.transaction_date, t.transaction_ref, t.counterparty, t.description
                        FROM breaks b JOIN transactions t ON t.row_id = b.transaction_id
                        WHERE b.run_id = :run AND b.status = 'OPEN' AND t.match_status = 'UNMATCHED'""")
                .param("run", runId)
                .query((rs, row) -> new Item(rs.getObject(1, UUID.class), Side.valueOf(rs.getString(2)), rs.getBigDecimal(3),
                        rs.getString(4), rs.getObject(5, LocalDate.class), rs.getString(6), rs.getString(7), rs.getString(8)))
                .list();
    }
}
