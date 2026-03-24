package com.finops.worker.service.matching;

import com.finops.worker.domain.entity.Transaction;

import java.math.BigDecimal;

/**
 * Strategy interface for transaction matching algorithms.
 *
 * Each strategy implements a different matching heuristic:
 *   - ExactMatchStrategy:     amount + date + opposite source type
 *   - FuzzyMatchStrategy:     Levenshtein distance on counterparty + Soundex
 *   - RuleBasedMatchStrategy: configurable field-level rules with weights
 *
 * The MatchingEngine iterates strategies in priority order and uses
 * the first one that produces a match above the confidence threshold.
 */
public interface MatchStrategy {

    /**
     * Determines if two transactions match according to this strategy.
     *
     * @param source the source transaction being matched
     * @param target the candidate transaction to match against
     * @return true if the transactions match
     */
    boolean matches(Transaction source, Transaction target);

    /**
     * Calculates the confidence score for a match (0.00 - 100.00).
     *
     * @param source the source transaction
     * @param target the matched target transaction
     * @return confidence score as BigDecimal
     */
    BigDecimal confidence(Transaction source, Transaction target);

    /**
     * Returns the strategy name for logging and configuration.
     */
    String strategyName();

    /**
     * Priority order — lower values execute first.
     * ExactMatch (1) → RuleBased (2) → Fuzzy (3)
     */
    int priority();
}
