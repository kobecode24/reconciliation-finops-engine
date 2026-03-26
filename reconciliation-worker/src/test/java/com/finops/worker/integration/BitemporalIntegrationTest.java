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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Bitemporal integration tests — validates the SQL:2011 close-and-insert
 * correction model against real PostgreSQL with Liquibase migrations.
 *
 * <p>Uses the Singleton Container pattern via {@link AbstractIntegrationTest}.
 *
 * <p>Key validations:
 * <ul>
 *   <li>T5.1: {@code @SQLRestriction} filters to current versions only</li>
 *   <li>T5.2: {@code HistoricalTransactionRepository} sees ALL versions</li>
 *   <li>T5.3: Point-in-time query ({@code findAsOf}) returns correct version</li>
 *   <li>T5.4: {@code @Version} optimistic lock → concurrent save throws</li>
 * </ul>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JacksonAutoConfiguration.class)
class BitemporalIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private HistoricalTransactionRepository historicalTransactionRepository;

    @Autowired
    private BatchRepository batchRepository;

    @Autowired
    private TestEntityManager entityManager;

    private ReconciliationBatch batch;

    @BeforeEach
    void setUp() {
        batch = batchRepository.save(ReconciliationBatch.builder()
            .id(UUID.randomUUID())
            .fileName("bitemporal_test.csv")
            .filePath("batches/bitemporal_test")
            .uploadedBy("test-analyst")
            .build());
    }

    @Test
    @DisplayName("T5.1: @SQLRestriction filters — only current version visible via TransactionRepository")
    void sqlRestrictionFiltersToCurrentVersionOnly() {
        UUID logicalTxId = UUID.randomUUID();
        Instant baseTime = Instant.parse("2026-03-01T10:00:00Z");

        // Version 1: current (system_to = infinity)
        Transaction currentVersion = Transaction.builder()
            .logicalTransactionId(logicalTxId)
            .batch(batch)
            .sourceType("BANK")
            .transactionRef("SWIFT-001")
            .amount(new BigDecimal("5000.00"))
            .transactionDate(LocalDate.of(2026, 3, 1))
            .matchStatus(MatchStatus.UNMATCHED)
            .validFrom(baseTime)
            .systemFrom(baseTime)
            // system_to defaults to infinity via @Builder.Default
            .build();

        // Version 2: historical (system_to = a past time, meaning closed)
        Transaction closedVersion = Transaction.builder()
            .logicalTransactionId(logicalTxId)
            .batch(batch)
            .sourceType("BANK")
            .transactionRef("SWIFT-001-OLD")
            .amount(new BigDecimal("4500.00"))
            .transactionDate(LocalDate.of(2026, 3, 1))
            .matchStatus(MatchStatus.UNMATCHED)
            .validFrom(baseTime.minusSeconds(3600))
            .systemFrom(baseTime.minusSeconds(3600))
            .systemTo(baseTime)  // CLOSED — not infinity
            .build();

        transactionRepository.save(currentVersion);
        transactionRepository.save(closedVersion);

        entityManager.flush();
        entityManager.clear();

        // TransactionRepository uses @SQLRestriction("system_to = 'infinity'")
        // → should only return the current version
        List<Transaction> all = transactionRepository.findAll();
        long matchingCount = all.stream()
            .filter(tx -> tx.getLogicalTransactionId() != null
                && tx.getLogicalTransactionId().equals(logicalTxId))
            .count();

        assertThat(matchingCount).isEqualTo(1);
    }

    @Test
    @DisplayName("T5.2: HistoricalTransactionRepository sees ALL versions (no @SQLRestriction)")
    void historicalRepoSeesAllVersions() {
        UUID logicalTxId = UUID.randomUUID();
        Instant baseTime = Instant.parse("2026-03-01T10:00:00Z");

        // Save two versions with the same logicalTxId
        transactionRepository.save(Transaction.builder()
            .logicalTransactionId(logicalTxId)
            .batch(batch)
            .sourceType("BANK")
            .transactionRef("SWIFT-V1")
            .amount(new BigDecimal("5000.00"))
            .transactionDate(LocalDate.of(2026, 3, 1))
            .matchStatus(MatchStatus.UNMATCHED)
            .validFrom(baseTime.minusSeconds(3600))
            .systemFrom(baseTime.minusSeconds(3600))
            .systemTo(baseTime) // closed
            .build());

        transactionRepository.save(Transaction.builder()
            .logicalTransactionId(logicalTxId)
            .batch(batch)
            .sourceType("BANK")
            .transactionRef("SWIFT-V2")
            .amount(new BigDecimal("5500.00"))
            .transactionDate(LocalDate.of(2026, 3, 1))
            .matchStatus(MatchStatus.UNMATCHED)
            .validFrom(baseTime)
            .systemFrom(baseTime)
            // system_to = infinity (current)
            .build());

        entityManager.flush();
        entityManager.clear();

        List<HistoricalTransaction> history =
            historicalTransactionRepository.findByLogicalTransactionIdOrderBySystemFromDesc(logicalTxId);

        assertThat(history).hasSize(2);
        assertThat(history.get(0).getSystemFrom()).isAfter(history.get(1).getSystemFrom());
    }

    @Test
    @DisplayName("T5.3: findAsOf returns version that was current at a given point-in-time")
    void findAsOfReturnsCorrectVersion() {
        UUID logicalTxId = UUID.randomUUID();
        Instant t1 = Instant.parse("2026-03-01T10:00:00Z");
        Instant t2 = Instant.parse("2026-03-05T10:00:00Z");

        // Version 1: system_from=t1, system_to=t2 (closed at t2)
        transactionRepository.save(Transaction.builder()
            .logicalTransactionId(logicalTxId)
            .batch(batch)
            .sourceType("BANK")
            .transactionRef("SWIFT-V1")
            .amount(new BigDecimal("5000.00"))
            .transactionDate(LocalDate.of(2026, 3, 1))
            .matchStatus(MatchStatus.UNMATCHED)
            .validFrom(t1)
            .systemFrom(t1)
            .systemTo(t2)
            .build());

        // Version 2: system_from=t2, system_to=infinity (current)
        transactionRepository.save(Transaction.builder()
            .logicalTransactionId(logicalTxId)
            .batch(batch)
            .sourceType("BANK")
            .transactionRef("SWIFT-V2-CORRECTED")
            .amount(new BigDecimal("5500.00"))
            .transactionDate(LocalDate.of(2026, 3, 1))
            .matchStatus(MatchStatus.UNMATCHED)
            .validFrom(t2)
            .systemFrom(t2)
            .build());

        entityManager.flush();
        entityManager.clear();

        // Query: what was the version at t1 + 2 hours?
        Instant asOfTime = t1.plusSeconds(7200);
        List<HistoricalTransaction> result = historicalTransactionRepository.findAsOf(logicalTxId, asOfTime);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getTransactionRef()).isEqualTo("SWIFT-V1");
        assertThat(result.get(0).getAmount()).isEqualByComparingTo(new BigDecimal("5000.00"));
    }

    @Test
    @DisplayName("T5.4: @Version optimistic lock — concurrent save throws ObjectOptimisticLockingFailureException")
    void optimisticLockConflict() {
        Transaction tx = transactionRepository.save(Transaction.builder()
            .logicalTransactionId(UUID.randomUUID())
            .batch(batch)
            .sourceType("BANK")
            .transactionRef("SWIFT-OPT-LOCK")
            .amount(new BigDecimal("5000.00"))
            .transactionDate(LocalDate.of(2026, 3, 1))
            .matchStatus(MatchStatus.AI_SUGGESTED)
            .validFrom(Instant.now())
            .systemFrom(Instant.now())
            .build());

        entityManager.flush();
        entityManager.clear();

        // Read entity into L1 cache (version=0)
        Transaction read = transactionRepository.findById(tx.getRowId()).orElseThrow();

        // Simulate a concurrent transaction bumping the version behind
        // Hibernate's back using native SQL (bypasses L1 cache).
        entityManager.getEntityManager().createNativeQuery(
                "UPDATE transactions SET version = version + 1, match_status = 'APPROVED' WHERE row_id = :id")
            .setParameter("id", tx.getRowId())
            .executeUpdate();

        // 'read' is still managed with stale version=0
        // Hibernate will generate UPDATE ... WHERE version=0, which matches 0 rows
        read.setMatchStatus(MatchStatus.REJECTED);
        assertThatThrownBy(() -> transactionRepository.saveAndFlush(read))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }
}
