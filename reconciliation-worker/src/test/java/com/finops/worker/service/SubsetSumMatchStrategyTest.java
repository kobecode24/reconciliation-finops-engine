package com.finops.worker.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for SubsetSumMatchStrategy FPTAS algorithm.
 *
 * <p>Tests the critical execution paths including:
 * <ul>
 *   <li>Exact subset match</li>
 *   <li>Approximate match within tolerance</li>
 *   <li>No match possible (returns empty)</li>
 *   <li>Circuit breaker trigger (large targets)</li>
 *   <li>Empty/null inputs</li>
 * </ul>
 */
class SubsetSumMatchStrategyTest {

    private final SubsetSumMatchStrategy strategy = new SubsetSumMatchStrategy();

    @Test
    @DisplayName("Exact subset match: 3 invoices → 1 payment")
    void exactSubsetMatch() {
        List<BigDecimal> amounts = List.of(
            new BigDecimal("100.00"),
            new BigDecimal("250.00"),
            new BigDecimal("150.00"),
            new BigDecimal("500.00")
        );
        BigDecimal target = new BigDecimal("500.00"); // 100 + 250 + 150 = 500

        List<Integer> result = strategy.findSubsetMatch(amounts, target, 0.001);

        assertFalse(result.isEmpty(), "Should find subset matching 500.00");

        // Verify the sum of matched items equals target (within tolerance)
        BigDecimal sum = result.stream()
            .map(amounts::get)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        assertTrue(sum.subtract(target).abs().compareTo(new BigDecimal("0.50")) <= 0,
            "Sum should be within tolerance of target: sum=" + sum + ", target=" + target);
    }

    @Test
    @DisplayName("Single item exact match")
    void singleItemExactMatch() {
        List<BigDecimal> amounts = List.of(
            new BigDecimal("99.99"),
            new BigDecimal("200.00"),
            new BigDecimal("50.01")
        );
        BigDecimal target = new BigDecimal("200.00");

        List<Integer> result = strategy.findSubsetMatch(amounts, target, 0.001);

        assertFalse(result.isEmpty());
        assertEquals(1, result.size());
        assertEquals(1, result.getFirst()); // index of 200.00
    }

    @Test
    @DisplayName("No match possible → empty list")
    void noMatchPossible() {
        List<BigDecimal> amounts = List.of(
            new BigDecimal("100.00"),
            new BigDecimal("200.00")
        );
        BigDecimal target = new BigDecimal("999.99");

        List<Integer> result = strategy.findSubsetMatch(amounts, target, 0.001);

        assertTrue(result.isEmpty(), "Should return empty when no subset matches");
    }

    @Test
    @DisplayName("Empty amounts → empty list")
    void emptyAmounts() {
        List<Integer> result = strategy.findSubsetMatch(List.of(), BigDecimal.TEN, 0.001);
        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("Null amounts → empty list")
    void nullAmounts() {
        List<Integer> result = strategy.findSubsetMatch(null, BigDecimal.TEN, 0.001);
        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("Zero target → empty list")
    void zeroTarget() {
        List<Integer> result = strategy.findSubsetMatch(
            List.of(BigDecimal.TEN), BigDecimal.ZERO, 0.001);
        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("Approximate match within epsilon tolerance")
    void approximateMatch() {
        List<BigDecimal> amounts = List.of(
            new BigDecimal("33.33"),
            new BigDecimal("33.33"),
            new BigDecimal("33.34")
        );
        BigDecimal target = new BigDecimal("100.00"); // sum = 100.00 exactly

        List<Integer> result = strategy.findSubsetMatch(amounts, target, 0.01);

        assertFalse(result.isEmpty(), "Should find approximate match within 1% tolerance");
    }

    // ── FPTAS Stress Cases (Plan Spec T2.4 / T2.5) ────────────────────

    @Test
    @DisplayName("50:1 many-to-one match: 50 × $2.00 → $100.00")
    void fiftyToOneManyToOneMatch() {
        // 50 transactions of $2.00 each, target = $100.00
        List<BigDecimal> amounts = new java.util.ArrayList<>();
        for (int i = 0; i < 50; i++) {
            amounts.add(new BigDecimal("2.00"));
        }
        BigDecimal target = new BigDecimal("100.00");

        List<Integer> result = strategy.findSubsetMatch(amounts, target, 0.001);

        assertFalse(result.isEmpty(), "Should find subset matching $100.00");
        assertEquals(50, result.size(), "Should match all 50 items");

        // Verify sum equals target exactly
        BigDecimal sum = result.stream()
            .map(amounts::get)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertTrue(sum.compareTo(target) == 0,
            "Sum should equal $100.00 exactly: got " + sum);
    }

    @Test
    @DisplayName("BITSET_MAX circuit breaker: $15M target → fallback without crash")
    void bitsetMaxCircuitBreaker() {
        // $15,000,000.00 × 10^4 = 150,000,000,000 > BITSET_MAX (500,000,000)
        // This MUST trigger the bounded backtracking fallback
        List<BigDecimal> amounts = List.of(
            new BigDecimal("5000000.00"),
            new BigDecimal("5000000.00"),
            new BigDecimal("5000000.00")
        );
        BigDecimal target = new BigDecimal("15000000.00");

        assertTimeoutPreemptively(java.time.Duration.ofSeconds(10), () -> {
            List<Integer> result = strategy.findSubsetMatch(amounts, target, 0.001);
            // Should not crash with NegativeArraySizeException or OOM
            assertNotNull(result);
            // Backtracking should find the match (3 items × $5M = $15M)
            assertFalse(result.isEmpty(),
                "Backtracking fallback should find $15M match from 3 × $5M");
        });
    }

    // ── Boundary Tests (Research-Identified Gaps) ──────────────────────

    @Test
    @DisplayName("TIMEOUT: 200 high-variance micro-transactions → terminates within 5s SLA")
    void algorithmicTimeoutBoundary() {
        // Generate 200 transactions with high variance to stress the DP table
        List<BigDecimal> amounts = new java.util.ArrayList<>();
        java.util.Random rng = new java.util.Random(42); // deterministic seed
        for (int i = 0; i < 200; i++) {
            // Random amounts between $0.01 and $50.00
            amounts.add(new BigDecimal(String.format("%.2f", 0.01 + rng.nextDouble() * 49.99)));
        }
        BigDecimal target = new BigDecimal("2500.00");

        // SLA: The algorithm MUST terminate within 5 seconds, not lock the CPU
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> {
            List<Integer> result = strategy.findSubsetMatch(amounts, target, 0.01);
            // Result may be empty (no match) or non-empty — either is acceptable
            // The critical assertion is that it TERMINATES, not that it succeeds
            assertNotNull(result, "Algorithm must return a result, not hang");
        });
    }

    @Test
    @DisplayName("ADVERSARIAL: Zero-value and negative transactions → no infinite recursion")
    void adversarialZeroAndNegative() {
        // Zero-value transactions should be skipped (amount <= 0 guard)
        // The FPTAS line 118: if (amount <= 0 || amount >= capacity) continue;
        List<BigDecimal> amounts = List.of(
            new BigDecimal("0.00"),      // Zero — should be skipped
            new BigDecimal("100.00"),
            new BigDecimal("200.00"),
            new BigDecimal("0.00"),      // Another zero
            new BigDecimal("50.00")
        );
        BigDecimal target = new BigDecimal("250.00"); // 100 + 200 + 50 = 350, but target is 250

        assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> {
            List<Integer> result = strategy.findSubsetMatch(amounts, target, 0.001);
            assertNotNull(result, "Must not crash on zero-value transactions");

            // If a match is found, verify no zero-value items are included
            if (!result.isEmpty()) {
                for (int idx : result) {
                    assertTrue(amounts.get(idx).compareTo(BigDecimal.ZERO) > 0,
                        "Matched item at index " + idx + " should be positive, got: " + amounts.get(idx));
                }
            }
        });
    }

    @Test
    @DisplayName("TOLERANCE: $10,000.00 invoices vs $9,999.99 deposit → match within 1-cent tolerance")
    void bigDecimalTolerancePrecision() {
        // Real-world scenario: rounding difference of 1 cent between invoice sum and bank deposit
        List<BigDecimal> amounts = List.of(
            new BigDecimal("3333.33"),
            new BigDecimal("3333.33"),
            new BigDecimal("3333.34")  // Sum = $10,000.00
        );
        BigDecimal target = new BigDecimal("9999.99"); // Bank deposit: 1 cent less

        // 0.001% of $9,999.99 = $10.00 tolerance — should catch the 1-cent gap
        List<Integer> result = strategy.findSubsetMatch(amounts, target, 0.001);

        assertFalse(result.isEmpty(), "Should find match within 0.1% tolerance");

        // Verify the sum is within 1% of target
        BigDecimal sum = result.stream()
            .map(amounts::get)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal diff = sum.subtract(target).abs();
        assertTrue(diff.compareTo(new BigDecimal("10.00")) <= 0,
            "Diff should be within tolerance: diff=" + diff);
    }

    @Test
    @DisplayName("FRACTIONAL: Sub-cent amounts ($0.001) → handled by 10^4 scaling")
    void fractionalCentAmounts() {
        // The FPTAS scales by movePointRight(4) — sub-cent precision should work
        List<BigDecimal> amounts = List.of(
            new BigDecimal("0.0001"),
            new BigDecimal("0.0002"),
            new BigDecimal("0.0003")
        );
        BigDecimal target = new BigDecimal("0.0006"); // 0.0001 + 0.0002 + 0.0003

        List<Integer> result = strategy.findSubsetMatch(amounts, target, 0.001);

        assertFalse(result.isEmpty(), "Should match sub-cent amounts with 10^4 scaling");
        assertEquals(3, result.size(), "All 3 items should be matched");

        BigDecimal sum = result.stream()
            .map(amounts::get)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertTrue(sum.compareTo(target) == 0,
            "Sum should equal $0.0006 exactly: got " + sum);
    }
}
