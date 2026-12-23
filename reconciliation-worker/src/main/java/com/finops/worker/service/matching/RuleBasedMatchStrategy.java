package com.finops.worker.service.matching;

import com.finops.worker.domain.entity.Transaction;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * Rule-based match strategy — configurable field-level matching with weighted scoring.
 *
 * Rules:
 *   1. Exact amount match (weight: 40)
 *   2. Same transaction date (weight: 25)
 *   3. Opposite source type (weight: 15) — required, as is the same currency
 *   4. Matching counterparty (weight: 10)
 *   5. Matching transaction reference (weight: 10)
 *
 * Total possible: 100. Match threshold: ≥ 65 points.
 * Confidence = weighted score as percentage.
 *
 * Priority 2 — runs between ExactMatch (1) and FuzzyMatch (3).
 */
@Slf4j
@Component
@Order(2)
public class RuleBasedMatchStrategy implements MatchStrategy {

    private static final int MATCH_THRESHOLD = 65;

    private static final int WEIGHT_AMOUNT = 40;
    private static final int WEIGHT_DATE = 25;
    private static final int WEIGHT_SOURCE_TYPE = 15;
    private static final int WEIGHT_COUNTERPARTY = 10;
    private static final int WEIGHT_REFERENCE = 10;

    @Override
    public boolean matches(Transaction source, Transaction target) {
        // Source type must be opposite — hard requirement
        if (source.getSourceType().equals(target.getSourceType())) {
            return false;
        }
        if (!MatchStrategy.sameCurrency(source, target)) {
            return false;
        }
        return calculateScore(source, target) >= MATCH_THRESHOLD;
    }

    @Override
    public BigDecimal confidence(Transaction source, Transaction target) {
        int score = calculateScore(source, target);
        return new BigDecimal(score).setScale(2);
    }

    /**
     * Without a limit, amount + counterparty alone reach the threshold, so e.g. two monthly
     * payments of the same rent would match each other.
     */
    @Override
    public int dateWindowDays() {
        return 3;
    }

    @Override
    public String strategyName() {
        return "RULE_BASED";
    }

    @Override
    public int priority() {
        return 2;
    }

    /**
     * Calculates weighted score across all rules.
     */
    private int calculateScore(Transaction source, Transaction target) {
        int score = 0;

        // Rule 1: Exact amount match
        if (source.getAmount() != null && target.getAmount() != null
                && source.getAmount().compareTo(target.getAmount()) == 0) {
            score += WEIGHT_AMOUNT;
        }

        // Rule 2: Same transaction date
        if (source.getTransactionDate() != null && target.getTransactionDate() != null
                && source.getTransactionDate().equals(target.getTransactionDate())) {
            score += WEIGHT_DATE;
        }

        // Rule 3: Opposite source type (always true if we reach here)
        score += WEIGHT_SOURCE_TYPE;

        // Rule 4: Matching counterparty
        if (source.getCounterparty() != null && target.getCounterparty() != null
                && source.getCounterparty().equalsIgnoreCase(target.getCounterparty())) {
            score += WEIGHT_COUNTERPARTY;
        }

        // Rule 5: Matching transaction reference
        if (source.getTransactionRef() != null && target.getTransactionRef() != null
                && (source.getTransactionRef().contains(target.getTransactionRef())
                    || target.getTransactionRef().contains(source.getTransactionRef()))) {
            score += WEIGHT_REFERENCE;
        }

        return score;
    }
}
