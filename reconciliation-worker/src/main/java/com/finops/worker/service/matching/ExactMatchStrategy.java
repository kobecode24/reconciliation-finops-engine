package com.finops.worker.service.matching;

import com.finops.worker.domain.entity.Transaction;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * Exact match strategy — the highest-confidence matching algorithm.
 *
 * Criteria: currency + amount + transaction_date + opposite source_type (BANK ↔ ERP).
 * Base confidence: 95.00
 * Bonus: +3.00 for matching counterparty, +2.00 for matching transaction reference.
 *
 * This is the original matching logic extracted from the monolithic MatchingEngine.
 */
@Slf4j
@Component
@Order(1)
public class ExactMatchStrategy implements MatchStrategy {

    // Change 23: Static constants — prevents 1M+ temporary BigDecimal allocations per batch
    private static final BigDecimal BASE_CONFIDENCE = new BigDecimal("95.00");
    private static final BigDecimal COUNTERPARTY_BONUS = new BigDecimal("3.00");
    private static final BigDecimal REFERENCE_BONUS = new BigDecimal("2.00");
    private static final BigDecimal MAX_CONFIDENCE = new BigDecimal("100.00");


    @Override
    public boolean matches(Transaction source, Transaction target) {
        if (source.getAmount() == null || target.getAmount() == null) return false;
        if (source.getTransactionDate() == null || target.getTransactionDate() == null) return false;

        return MatchStrategy.sameCurrency(source, target)
                && source.getAmount().compareTo(target.getAmount()) == 0
                && source.getTransactionDate().equals(target.getTransactionDate())
                && !source.getSourceType().equals(target.getSourceType());
    }

    @Override
    public BigDecimal confidence(Transaction source, Transaction target) {
        BigDecimal score = BASE_CONFIDENCE;

        // Bonus for matching counterparty
        if (source.getCounterparty() != null && target.getCounterparty() != null
                && source.getCounterparty().equalsIgnoreCase(target.getCounterparty())) {
            score = score.add(COUNTERPARTY_BONUS);
        }

        // Bonus for matching transaction reference pattern
        if (source.getTransactionRef() != null && target.getTransactionRef() != null
                && source.getTransactionRef().contains(target.getTransactionRef())) {
            score = score.add(REFERENCE_BONUS);
        }

        return score.min(MAX_CONFIDENCE);
    }

    @Override
    public String strategyName() {
        return "EXACT_MATCH";
    }

    @Override
    public int priority() {
        return 1;
    }
}
