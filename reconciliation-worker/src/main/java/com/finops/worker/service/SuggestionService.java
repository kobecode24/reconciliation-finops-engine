package com.finops.worker.service;

import com.finops.worker.domain.dto.AISuggestion;
import com.finops.worker.domain.entity.MatchGroup;
import com.finops.worker.domain.enums.GroupStatus;
import com.finops.worker.matching.Item;
import com.finops.worker.matching.MatchRule;
import com.finops.worker.matching.Side;
import com.finops.worker.service.EventPublisher.Action;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Asks the language model about the open items of a run. Its answers become proposals; a person
 * decides on every one of them.
 */
@Slf4j
@Service
public class SuggestionService {

    private static final int MAX_CANDIDATES = 20;
    private static final double MIN_CONFIDENCE = 60;

    private final Optional<AIExceptionAnalyzer> analyzer;
    private final JdbcClient jdbc;
    private final MatchStore store;
    private final EventPublisher events;
    private final TransactionTemplate transaction;
    private final int maxItems;
    private final BigDecimal minAmount;
    private final String model;

    public SuggestionService(Optional<AIExceptionAnalyzer> analyzer, JdbcClient jdbc, MatchStore store,
                             EventPublisher events, TransactionTemplate transaction,
                             @Value("${reconciliation.ai.max-items-per-run}") int maxItems,
                             @Value("${reconciliation.ai.min-materiality-amount}") BigDecimal minAmount,
                             @Value("${spring.ai.ollama.chat.model}") String model) {
        this.analyzer = analyzer;
        this.jdbc = jdbc;
        this.store = store;
        this.events = events;
        this.transaction = transaction;
        this.maxItems = maxItems;
        this.minAmount = minAmount;
        this.model = model;
    }

    public void suggest(UUID runId) {
        if (analyzer.isEmpty()) {
            return;
        }
        List<Item> open = openItems(runId);
        List<Item> questions = open.stream()
                .filter(item -> item.side() == Side.BANK && item.amount().abs().compareTo(minAmount) >= 0)
                .sorted(Comparator.comparing((Item item) -> item.amount().abs()).reversed())
                .limit(maxItems).toList();
        List<Item> candidates = new ArrayList<>(open.stream().filter(item -> item.side() == Side.ERP).toList());

        for (Item item : questions) {
            List<Item> closest = candidates.stream()
                    .filter(candidate -> candidate.amount().signum() == item.amount().signum())
                    .sorted(Comparator.comparing((Item candidate) -> distance(item, candidate)).thenComparing(Item::id))
                    .limit(MAX_CANDIDATES).toList();
            if (closest.isEmpty()) {
                continue;
            }
            Optional<AISuggestion> answer;
            try {
                answer = analyzer.get().analyze(item, closest);
            } catch (RuntimeException e) {
                // It would fail for the other items too. They stay open, which is always correct
                log.warn("The model cannot be reached, run {} goes on without it: {}", runId, e.getMessage());
                return;
            }
            answer.filter(suggestion -> suggestion.confidenceScore() >= MIN_CONFIDENCE)
                    .ifPresent(suggestion -> chosen(suggestion, closest).ifPresent(partner -> {
                        transaction.executeWithoutResult(status -> propose(runId, item, partner, suggestion));
                        candidates.remove(partner);
                    }));
        }
    }

    /** The model can name only a candidate it was given. */
    private static Optional<Item> chosen(AISuggestion suggestion, List<Item> candidates) {
        for (int i = 0; i < candidates.size(); i++) {
            if (AIExceptionAnalyzer.candidateId(i).equals(suggestion.suggestedMatchId())) {
                return Optional.of(candidates.get(i));
            }
        }
        return Optional.empty();
    }

    /** Relative difference of the amounts plus a little for every day. */
    private static double distance(Item a, Item b) {
        double amount = Math.abs(a.amount().subtract(b.amount()).doubleValue()) / Math.abs(a.amount().doubleValue());
        return (a.currency().equals(b.currency()) ? amount : 1) + Math.abs(ChronoUnit.DAYS.between(a.date(), b.date())) / 100.0;
    }

    private void propose(UUID runId, Item bank, Item erp, AISuggestion suggestion) {
        MatchGroup group = MatchGroup.builder()
                .id(UUID.randomUUID())
                .runId(runId)
                .rule(MatchRule.AI)
                .status(GroupStatus.PROPOSED)
                .residual(bank.currency().equals(erp.currency())
                        ? bank.amount().subtract(erp.amount()) : BigDecimal.ZERO)
                .currency(bank.currency())
                .confidence((int) Math.min(100, suggestion.confidenceScore()))
                .reason(suggestion.reasoning())
                .model(model)
                .build();
        store.insert(Map.of(group, List.of(bank.id(), erp.id())));
        events.audit("MATCH_SUGGESTED", Action.CREATE, "MatchGroup", group.getId(), EventPublisher.SYSTEM, null,
                Map.of("model", model, "confidence", group.getConfidence(), "transactions", List.of(bank.id(), erp.id())));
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
