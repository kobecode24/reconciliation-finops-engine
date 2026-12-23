package com.finops.worker.service.matching;

import com.finops.worker.domain.entity.Transaction;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.MathContext;

/**
 * Fuzzy match strategy — uses approximate matching for imperfect data.
 *
 * Criteria:
 *   - Amount within configurable tolerance (±0.5%)
 *   - Transaction dates within 3-day window
 *   - Opposite source types, same currency
 *   - Counterparty similarity (one name contains the other) raises confidence
 *
 * Confidence: 70.00 base, +15 for close amount, +10 for counterparty similarity.
 * Lower confidence than ExactMatch — used as fallback when exact fails.
 */
@Slf4j
@Component
@Order(3)
public class FuzzyMatchStrategy implements MatchStrategy {

    private static final BigDecimal AMOUNT_TOLERANCE = new BigDecimal("0.005"); // 0.5%
    private static final int DATE_WINDOW_DAYS = 3;

    // Change 23: Static constants — prevents temporary BigDecimal allocations per invocation
    private static final BigDecimal BASE_CONFIDENCE = new BigDecimal("70.00");
    private static final BigDecimal TIGHT_TOLERANCE = new BigDecimal("0.001");
    private static final BigDecimal AMOUNT_CLOSE_BONUS = new BigDecimal("15.00");
    private static final BigDecimal COUNTERPARTY_BONUS = new BigDecimal("10.00");
    private static final BigDecimal MAX_CONFIDENCE = new BigDecimal("100.00");

    @Override
    public boolean matches(Transaction source, Transaction target) {
        if (source.getAmount() == null || target.getAmount() == null) return false;
        if (source.getTransactionDate() == null || target.getTransactionDate() == null) return false;
        if (source.getSourceType().equals(target.getSourceType())) return false;
        if (!MatchStrategy.sameCurrency(source, target)) return false;

        // Amount within tolerance
        BigDecimal diff = source.getAmount().subtract(target.getAmount()).abs();
        BigDecimal threshold = source.getAmount().abs().multiply(AMOUNT_TOLERANCE, MathContext.DECIMAL64);
        if (diff.compareTo(threshold) > 0) return false;

        // Date within window
        long daysBetween = Math.abs(
                source.getTransactionDate().toEpochDay() - target.getTransactionDate().toEpochDay());
        return daysBetween <= DATE_WINDOW_DAYS;
    }

    @Override
    public BigDecimal confidence(Transaction source, Transaction target) {
        BigDecimal score = BASE_CONFIDENCE;

        // Bonus for very close amount (within 0.1%)
        BigDecimal diff = source.getAmount().subtract(target.getAmount()).abs();
        BigDecimal tightThreshold = source.getAmount().abs()
                .multiply(TIGHT_TOLERANCE, MathContext.DECIMAL64);
        if (diff.compareTo(tightThreshold) <= 0) {
            score = score.add(AMOUNT_CLOSE_BONUS);
        }

        // Bonus for counterparty similarity (simple case-insensitive contains)
        if (source.getCounterparty() != null && target.getCounterparty() != null) {
            String s = source.getCounterparty().toLowerCase();
            String t = target.getCounterparty().toLowerCase();
            if (s.contains(t) || t.contains(s)) {
                score = score.add(COUNTERPARTY_BONUS);
            }
        }

        return score.min(MAX_CONFIDENCE);
    }

    @Override
    public int dateWindowDays() {
        return DATE_WINDOW_DAYS;
    }

    @Override
    public BigDecimal amountTolerance() {
        return AMOUNT_TOLERANCE;
    }

    @Override
    public String strategyName() {
        return "FUZZY_MATCH";
    }

    @Override
    public int priority() {
        return 3;
    }
}
