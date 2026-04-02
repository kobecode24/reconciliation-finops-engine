package com.finops.worker.integration;

import com.finops.worker.domain.entity.HistoricalTransaction;
import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.BatchRepository;
import com.finops.worker.domain.repository.HistoricalTransactionRepository;
import com.finops.worker.domain.repository.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Bitemporal Forensic Query Tests — Section 8.7 of the Testing Plan.
 *
 * <p>Expands on {@link BitemporalIntegrationTest} (T5.1-T5.4) with SOC 2
 * forensic-precision scenarios that auditors may request:
 *
 * <ul>
 *   <li><strong>F1:</strong> 3-version correction chain with cross-time verification</li>
 *   <li><strong>F2:</strong> Boundary precision at exact {@code system_from} and {@code system_to}</li>
 *   <li><strong>F3:</strong> Query before any version exists → empty result</li>
 *   <li><strong>F4:</strong> Multi-entity isolation — concurrent corrections to different
 *       logical transactions do not leak across query results</li>
 *   <li><strong>F5:</strong> Full audit trail ordering — descending by system_from</li>
 * </ul>
 *
 * @see BitemporalIntegrationTest
 * @see <a href="https://en.wikipedia.org/wiki/Bitemporal_data">SQL:2011 Bitemporal</a>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JacksonAutoConfiguration.class)
@DisplayName("Bitemporal Forensic Query Expansion — SOC 2 Compliance")
class BitemporalForensicQueryTest extends AbstractIntegrationTest {

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private HistoricalTransactionRepository historicalTransactionRepository;

    @Autowired
    private BatchRepository batchRepository;

    @Autowired
    private TestEntityManager entityManager;

    private ReconciliationBatch batch;

    // Fixed timestamps for deterministic testing
    private static final Instant T1 = Instant.parse("2026-01-15T09:00:00Z");
    private static final Instant T2 = Instant.parse("2026-02-01T14:30:00Z");
    private static final Instant T3 = Instant.parse("2026-03-10T11:00:00Z");
    /** Far-future sentinel — matches @Builder.Default in Transaction entity */
    private static final Instant INFINITY = Instant.parse("9999-12-31T23:59:59Z");

    @BeforeEach
    void setUp() {
        batch = batchRepository.save(ReconciliationBatch.builder()
            .id(UUID.randomUUID())
            .fileName("forensic_test.csv")
            .filePath("batches/forensic_test")
            .uploadedBy("soc2-auditor")
            .build());
    }

    /**
     * Helper: persist a version of a logical transaction.
     */
    private Transaction saveVersion(UUID logicalTxId, String ref, BigDecimal amount,
                                     MatchStatus status, Instant validFrom,
                                     Instant systemFrom, Instant systemTo) {
        return transactionRepository.save(Transaction.builder()
            .logicalTransactionId(logicalTxId)
            .batch(batch)
            .sourceType("BANK")
            .transactionRef(ref)
            .amount(amount)
            .transactionDate(LocalDate.of(2026, 1, 15))
            .matchStatus(status)
            .validFrom(validFrom)
            .systemFrom(systemFrom)
            .systemTo(systemTo)
            .build());
    }

    // ── F1: 3-Version Correction Chain ───────────────────────────

    @Nested
    @DisplayName("F1: 3-version correction chain")
    class CorrectionChain {

        private UUID logicalTxId;

        @BeforeEach
        void insertThreeVersions() {
            logicalTxId = UUID.randomUUID();

            // V1: original entry $5000, active T1→T2
            saveVersion(logicalTxId, "SWIFT-V1", new BigDecimal("5000.00"),
                MatchStatus.UNMATCHED, T1, T1, T2);

            // V2: first correction $5500, active T2→T3
            saveVersion(logicalTxId, "SWIFT-V2", new BigDecimal("5500.00"),
                MatchStatus.AI_SUGGESTED, T2, T2, T3);

            // V3: final approved $5500.50, active T3→infinity
            saveVersion(logicalTxId, "SWIFT-V3-FINAL", new BigDecimal("5500.50"),
                MatchStatus.APPROVED, T3, T3, INFINITY);

            entityManager.flush();
            entityManager.clear();
        }

        @Test
        @DisplayName("query at T1+1h → returns V1 ($5000)")
        void queryAtT1ReturnsV1() {
            Instant queryTime = T1.plusSeconds(3600);
            List<HistoricalTransaction> result =
                historicalTransactionRepository.findAsOf(logicalTxId, queryTime);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getTransactionRef()).isEqualTo("SWIFT-V1");
            assertThat(result.get(0).getAmount()).isEqualByComparingTo("5000.00");
        }

        @Test
        @DisplayName("query at T2+1h → returns V2 ($5500)")
        void queryAtT2ReturnsV2() {
            Instant queryTime = T2.plusSeconds(3600);
            List<HistoricalTransaction> result =
                historicalTransactionRepository.findAsOf(logicalTxId, queryTime);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getTransactionRef()).isEqualTo("SWIFT-V2");
            assertThat(result.get(0).getAmount()).isEqualByComparingTo("5500.00");
        }

        @Test
        @DisplayName("query at T3+1h → returns V3 ($5500.50 — final approved)")
        void queryAtT3ReturnsV3() {
            Instant queryTime = T3.plusSeconds(3600);
            List<HistoricalTransaction> result =
                historicalTransactionRepository.findAsOf(logicalTxId, queryTime);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getTransactionRef()).isEqualTo("SWIFT-V3-FINAL");
            assertThat(result.get(0).getAmount()).isEqualByComparingTo("5500.50");
            assertThat(result.get(0).getMatchStatus()).isEqualTo("APPROVED");
        }

        @Test
        @DisplayName("full audit trail has 3 versions ordered by system_from DESC")
        void fullAuditTrailHasThreeVersions() {
            List<HistoricalTransaction> history =
                historicalTransactionRepository.findByLogicalTransactionIdOrderBySystemFromDesc(logicalTxId);

            assertThat(history).hasSize(3);
            // Ordered DESC: V3, V2, V1
            assertThat(history.get(0).getTransactionRef()).isEqualTo("SWIFT-V3-FINAL");
            assertThat(history.get(1).getTransactionRef()).isEqualTo("SWIFT-V2");
            assertThat(history.get(2).getTransactionRef()).isEqualTo("SWIFT-V1");
        }
    }

    // ── F2: Boundary Precision ───────────────────────────────────

    @Nested
    @DisplayName("F2: Exact timestamp boundary precision")
    class BoundaryPrecision {

        @Test
        @DisplayName("query at exact system_from → version IS returned (inclusive lower bound)")
        void queryAtExactSystemFromReturnsVersion() {
            UUID logicalTxId = UUID.randomUUID();
            saveVersion(logicalTxId, "BOUNDARY-TEST", new BigDecimal("1000.00"),
                MatchStatus.MATCHED, T1, T1, T2);

            entityManager.flush();
            entityManager.clear();

            // Query at exactly T1 — system_from <= T1 AND system_to > T1
            List<HistoricalTransaction> result =
                historicalTransactionRepository.findAsOf(logicalTxId, T1);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getTransactionRef()).isEqualTo("BOUNDARY-TEST");
        }

        @Test
        @DisplayName("query at exact system_to → version is NOT returned (exclusive upper bound)")
        void queryAtExactSystemToExcludesVersion() {
            UUID logicalTxId = UUID.randomUUID();
            saveVersion(logicalTxId, "BOUNDARY-UPPER", new BigDecimal("2000.00"),
                MatchStatus.MATCHED, T1, T1, T2);

            entityManager.flush();
            entityManager.clear();

            // Query at exactly T2 — system_to > T2 fails (system_to = T2)
            List<HistoricalTransaction> result =
                historicalTransactionRepository.findAsOf(logicalTxId, T2);

            assertThat(result).isEmpty();
        }
    }

    // ── F3: Query Before Any Version Exists ──────────────────────

    @Test
    @DisplayName("F3: query before any version exists → empty result")
    void queryBeforeAnyVersionReturnsEmpty() {
        UUID logicalTxId = UUID.randomUUID();
        saveVersion(logicalTxId, "FUTURE-TX", new BigDecimal("3000.00"),
            MatchStatus.UNMATCHED, T2, T2, INFINITY);

        entityManager.flush();
        entityManager.clear();

        // Query at T1 (before T2 when the version starts)
        List<HistoricalTransaction> result =
            historicalTransactionRepository.findAsOf(logicalTxId, T1);

        assertThat(result).isEmpty();
    }

    // ── F4: Multi-Entity Isolation ───────────────────────────────

    @Test
    @DisplayName("F4: concurrent corrections to different entities don't leak across queries")
    void multiEntityIsolation() {
        UUID txA = UUID.randomUUID();
        UUID txB = UUID.randomUUID();

        // Entity A: $100 at T1
        saveVersion(txA, "ENTITY-A", new BigDecimal("100.00"),
            MatchStatus.MATCHED, T1, T1, INFINITY);

        // Entity B: $999 at T1
        saveVersion(txB, "ENTITY-B", new BigDecimal("999.00"),
            MatchStatus.DISCREPANCY, T1, T1, INFINITY);

        entityManager.flush();
        entityManager.clear();

        // Query A at T1+1h — should ONLY return Entity A
        List<HistoricalTransaction> resultA =
            historicalTransactionRepository.findAsOf(txA, T1.plusSeconds(3600));
        assertThat(resultA).hasSize(1);
        assertThat(resultA.get(0).getTransactionRef()).isEqualTo("ENTITY-A");
        assertThat(resultA.get(0).getAmount()).isEqualByComparingTo("100.00");

        // Query B at T1+1h — should ONLY return Entity B
        List<HistoricalTransaction> resultB =
            historicalTransactionRepository.findAsOf(txB, T1.plusSeconds(3600));
        assertThat(resultB).hasSize(1);
        assertThat(resultB.get(0).getTransactionRef()).isEqualTo("ENTITY-B");
        assertThat(resultB.get(0).getAmount()).isEqualByComparingTo("999.00");
    }
}
