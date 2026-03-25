package com.finops.worker.service.matching;

import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for all three MatchStrategy implementations.
 * Ensures backward compatibility with original MatchingEngine logic
 * and validates fuzzy/rule-based edge cases.
 */
class MatchStrategyTest {

    // ─── ExactMatchStrategy ─────────────────────────────────────────────

    @Nested
    @DisplayName("ExactMatchStrategy")
    class ExactMatchTests {

        private final ExactMatchStrategy strategy = new ExactMatchStrategy();

        @Test
        @DisplayName("should match on exact amount + date + opposite source")
        void shouldMatchExact() {
            Transaction bank = txn("BANK", "1500.00", "2026-03-01", "ACME", null);
            Transaction erp = txn("ERP", "1500.00", "2026-03-01", null, null);

            assertThat(strategy.matches(bank, erp)).isTrue();
            assertThat(strategy.confidence(bank, erp))
                    .isGreaterThanOrEqualTo(new BigDecimal("95.00"));
        }

        @Test
        @DisplayName("should NOT match when amounts differ")
        void shouldNotMatchDifferentAmount() {
            Transaction bank = txn("BANK", "1500.00", "2026-03-01", null, null);
            Transaction erp = txn("ERP", "1499.99", "2026-03-01", null, null);

            assertThat(strategy.matches(bank, erp)).isFalse();
        }

        @Test
        @DisplayName("should NOT match same source type")
        void shouldNotMatchSameSource() {
            Transaction bank1 = txn("BANK", "1500.00", "2026-03-01", null, null);
            Transaction bank2 = txn("BANK", "1500.00", "2026-03-01", null, null);

            assertThat(strategy.matches(bank1, bank2)).isFalse();
        }

        @Test
        @DisplayName("should award counterparty bonus (+3)")
        void shouldAwardCounterpartyBonus() {
            Transaction bank = txn("BANK", "500.00", "2026-03-01", "ACME Corp", null);
            Transaction erp = txn("ERP", "500.00", "2026-03-01", "ACME Corp", null);

            assertThat(strategy.confidence(bank, erp)).isEqualTo(new BigDecimal("98.00"));
        }

        @Test
        @DisplayName("should award ref bonus (+2) and cap at 100")
        void shouldAwardRefBonusAndCap() {
            Transaction bank = txn("BANK", "500.00", "2026-03-01", "ACME", "REF-123");
            Transaction erp = txn("ERP", "500.00", "2026-03-01", "ACME", "REF-123");

            assertThat(strategy.confidence(bank, erp)).isEqualTo(new BigDecimal("100.00"));
        }

        @Test
        @DisplayName("should have priority 1")
        void shouldHavePriority1() {
            assertThat(strategy.priority()).isEqualTo(1);
            assertThat(strategy.strategyName()).isEqualTo("EXACT_MATCH");
        }
    }

    // ─── FuzzyMatchStrategy ─────────────────────────────────────────────

    @Nested
    @DisplayName("FuzzyMatchStrategy")
    class FuzzyMatchTests {

        private final FuzzyMatchStrategy strategy = new FuzzyMatchStrategy();

        @Test
        @DisplayName("should match within 0.5% amount tolerance")
        void shouldMatchWithinTolerance() {
            Transaction bank = txn("BANK", "1000.00", "2026-03-01", null, null);
            Transaction erp = txn("ERP", "1004.00", "2026-03-01", null, null); // 0.4% diff

            assertThat(strategy.matches(bank, erp)).isTrue();
        }

        @Test
        @DisplayName("should NOT match beyond 0.5% tolerance")
        void shouldNotMatchBeyondTolerance() {
            Transaction bank = txn("BANK", "1000.00", "2026-03-01", null, null);
            Transaction erp = txn("ERP", "1006.00", "2026-03-01", null, null); // 0.6% diff

            assertThat(strategy.matches(bank, erp)).isFalse();
        }

        @Test
        @DisplayName("should match within 3-day date window")
        void shouldMatchWithinDateWindow() {
            Transaction bank = txn("BANK", "1000.00", "2026-03-01", null, null);
            Transaction erp = txn("ERP", "1000.00", "2026-03-04", null, null); // 3 days later

            assertThat(strategy.matches(bank, erp)).isTrue();
        }

        @Test
        @DisplayName("should NOT match beyond 3-day window")
        void shouldNotMatchBeyondDateWindow() {
            Transaction bank = txn("BANK", "1000.00", "2026-03-01", null, null);
            Transaction erp = txn("ERP", "1000.00", "2026-03-05", null, null); // 4 days later

            assertThat(strategy.matches(bank, erp)).isFalse();
        }

        @Test
        @DisplayName("should award counterparty similarity bonus (+10)")
        void shouldAwardCounterpartySimilarity() {
            Transaction bank = txn("BANK", "1000.00", "2026-03-01", "ACME Corp", null);
            Transaction erp = txn("ERP", "1000.00", "2026-03-01", "ACME", null);

            // "ACME" is contained in "ACME Corp"
            assertThat(strategy.confidence(bank, erp))
                    .isGreaterThanOrEqualTo(new BigDecimal("80.00"));
        }

        @Test
        @DisplayName("should have priority 3")
        void shouldHavePriority3() {
            assertThat(strategy.priority()).isEqualTo(3);
            assertThat(strategy.strategyName()).isEqualTo("FUZZY_MATCH");
        }
    }

    // ─── RuleBasedMatchStrategy ─────────────────────────────────────────

    @Nested
    @DisplayName("RuleBasedMatchStrategy")
    class RuleBasedMatchTests {

        private final RuleBasedMatchStrategy strategy = new RuleBasedMatchStrategy();

        @Test
        @DisplayName("should match with amount + date + opposite source (80 points)")
        void shouldMatchWithSufficientScore() {
            Transaction bank = txn("BANK", "250.00", "2026-03-01", null, null);
            Transaction erp = txn("ERP", "250.00", "2026-03-01", null, null);

            // amount(40) + date(25) + source(15) = 80 ≥ 65
            assertThat(strategy.matches(bank, erp)).isTrue();
            assertThat(strategy.confidence(bank, erp)).isEqualTo(new BigDecimal("80.00"));
        }

        @Test
        @DisplayName("should NOT match when only source type differs (15 points)")
        void shouldNotMatchInsufficientScore() {
            Transaction bank = txn("BANK", "250.00", "2026-03-01", null, null);
            Transaction erp = txn("ERP", "999.00", "2026-06-15", null, null);

            // only source(15) = 15 < 65
            assertThat(strategy.matches(bank, erp)).isFalse();
        }

        @Test
        @DisplayName("should award all bonuses for full match (100 points)")
        void shouldAwardFullScore() {
            Transaction bank = txn("BANK", "250.00", "2026-03-01", "ACME", "REF-001");
            Transaction erp = txn("ERP", "250.00", "2026-03-01", "ACME", "REF-001");

            // amount(40) + date(25) + source(15) + counterparty(10) + ref(10) = 100
            assertThat(strategy.confidence(bank, erp)).isEqualTo(new BigDecimal("100.00"));
        }

        @Test
        @DisplayName("should NOT match same source type")
        void shouldRejectSameSource() {
            Transaction bank1 = txn("BANK", "250.00", "2026-03-01", "ACME", "REF-001");
            Transaction bank2 = txn("BANK", "250.00", "2026-03-01", "ACME", "REF-001");

            assertThat(strategy.matches(bank1, bank2)).isFalse();
        }

        @Test
        @DisplayName("should have priority 2")
        void shouldHavePriority2() {
            assertThat(strategy.priority()).isEqualTo(2);
            assertThat(strategy.strategyName()).isEqualTo("RULE_BASED");
        }
    }

    // ─── Test Helper ────────────────────────────────────────────────────

    private static Transaction txn(String source, String amount, String date,
                                    String counterparty, String ref) {
        return Transaction.builder()
                .rowId(UUID.randomUUID())
                .sourceType(source)
                .amount(new BigDecimal(amount))
                .transactionDate(LocalDate.parse(date))
                .counterparty(counterparty)
                .transactionRef(ref)
                .matchStatus(MatchStatus.UNMATCHED)
                .build();
    }
}
