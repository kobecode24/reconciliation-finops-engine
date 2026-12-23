package com.finops.worker.matching;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/**
 * The tolerances of the matching.
 *
 * @param amountTolerancePercent  allowed difference as a share of the amount
 * @param amountToleranceAbsolute allowed difference in money; the smaller of the two counts
 * @param dateWindowDays          allowed distance of the dates for single matches
 * @param referenceWindowDays     the same if the reference is equal
 * @param nameSimilarity          from which similarity (0 to 1) two names count as the same party
 * @param maxGroupSize            most items one payment can settle; 1 switches this pass off
 * @param groupWindowDays         allowed distance of the dates in one-to-many matches
 * @param fxTolerancePercent      allowed difference after currency conversion; 0 switches this pass off
 */
public record RuleSet(
        @NotNull @DecimalMin("0") @DecimalMax("10") BigDecimal amountTolerancePercent,
        @NotNull @DecimalMin("0") BigDecimal amountToleranceAbsolute,
        @Min(0) @Max(60) int dateWindowDays,
        @Min(0) @Max(365) int referenceWindowDays,
        @DecimalMin("0.7") @DecimalMax("1") double nameSimilarity,
        @Min(1) @Max(6) int maxGroupSize,
        @Min(0) @Max(120) int groupWindowDays,
        @NotNull @DecimalMin("0") @DecimalMax("10") BigDecimal fxTolerancePercent
) {
    public static final RuleSet DEFAULT = new RuleSet(
            new BigDecimal("0.5"), new BigDecimal("5.00"), 3, 90, 0.88, 5, 45, new BigDecimal("1.0"));

    /** The largest accepted difference for an amount. */
    public BigDecimal tolerance(BigDecimal amount) {
        return percentOf(amount, amountTolerancePercent).min(amountToleranceAbsolute);
    }

    BigDecimal fxTolerance(BigDecimal amount) {
        return percentOf(amount, fxTolerancePercent);
    }

    private static BigDecimal percentOf(BigDecimal amount, BigDecimal percent) {
        return amount.abs().multiply(percent).movePointLeft(2);
    }
}
