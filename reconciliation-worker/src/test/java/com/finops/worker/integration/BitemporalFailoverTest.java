package com.finops.worker.integration;

import com.finops.worker.domain.entity.HistoricalTransaction;
import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.BatchRepository;
import com.finops.worker.domain.repository.HistoricalTransactionRepository;
import com.finops.worker.domain.repository.TransactionRepository;
import com.finops.worker.service.TransactionCorrectionService;
import io.temporal.worker.Worker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * BCDR Clock Skew Resilience — validates transaction correction behavior
 * under simulated datacenter failover scenarios.
 *
 * <p><strong>Context Cache Strategy:</strong> Uses {@code @MockitoBean Clock}
 * (Spring Boot 3.4+) which creates ONE additional context but allows dynamic
 * time control via {@code Mockito.when(clock.instant())} per test method.
 * This is superior to {@code @TestConfiguration} which would create a separate
 * context per test class (context cache poisoning).
 *
 * <p><strong>Source:</strong> Spring Boot Issue #7174, Spring Docs context caching.
 *
 * <p>Key validations:
 * <ul>
 *   <li>T8.1: Normal clock → timestamps monotonically increasing</li>
 *   <li>T8.2: Forward skew → timestamps ahead but still valid</li>
 *   <li>T8.3: Backward skew → defensive bounding prevents GiST crash</li>
 * </ul>
 */
@SpringBootTest
class BitemporalFailoverTest extends AbstractIntegrationTest {

    @MockitoBean
    private Clock clock;

    /** Creating the real worker needs a running Temporal server */
    @MockitoBean
    private Worker reconciliationWorker;

    @Autowired
    private TransactionCorrectionService correctionService;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private HistoricalTransactionRepository historicalTransactionRepository;

    @Autowired
    private BatchRepository batchRepository;

    private ReconciliationBatch batch;

    @BeforeEach
    void setUp() {
        batch = batchRepository.save(ReconciliationBatch.builder()
            .id(UUID.randomUUID())
            .fileName("bcdr_test.csv")
            .filePath("batches/bcdr_test")
            .uploadedBy("bcdr-analyst")
            .build());
    }

    @Test
    @DisplayName("T8.1: Normal clock — correction timestamps monotonically increasing")
    void normalClock_timestampsMonotonic() {
        Instant now = Instant.parse("2026-03-15T10:00:00Z");
        when(clock.instant()).thenReturn(now);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);

        // Create initial transaction
        UUID logicalTxId = UUID.randomUUID();
        Transaction original = transactionRepository.save(Transaction.builder()
            .logicalTransactionId(logicalTxId)
            .batch(batch)
            .sourceType("BANK")
            .transactionRef("BCDR-NORMAL-001")
            .amount(new BigDecimal("5000.00"))
            .transactionDate(LocalDate.of(2026, 3, 15))
            .matchStatus(MatchStatus.UNMATCHED)
            .validFrom(Instant.parse("2026-03-15T09:00:00Z"))
            .systemFrom(Instant.parse("2026-03-15T09:00:00Z"))
            .build());

        // Advance clock by 5 minutes for correction
        Instant correctionTime = now.plusSeconds(300);
        when(clock.instant()).thenReturn(correctionTime);

        Transaction corrected = correctionService.correctTransaction(
            logicalTxId, new BigDecimal("5500.00"), null, null,
            "Normal clock correction", "checker-1");

        // Assert timestamps are monotonically increasing
        assertThat(corrected.getSystemFrom()).isAfter(original.getSystemFrom());

        // Verify via historical repo
        List<HistoricalTransaction> history =
            historicalTransactionRepository.findByLogicalTransactionIdOrderBySystemFromDesc(logicalTxId);
        assertThat(history).hasSize(2);
        assertThat(history.get(0).getSystemFrom()).isAfter(history.get(1).getSystemFrom());
    }

    @Test
    @DisplayName("T8.2: 2-second forward skew — timestamps ahead but still valid")
    void forwardSkew_timestampsMonotonic() {
        Instant baseTime = Instant.parse("2026-03-15T10:00:00Z");
        when(clock.instant()).thenReturn(baseTime);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);

        UUID logicalTxId = UUID.randomUUID();
        transactionRepository.save(Transaction.builder()
            .logicalTransactionId(logicalTxId)
            .batch(batch)
            .sourceType("BANK")
            .transactionRef("BCDR-FWD-001")
            .amount(new BigDecimal("5000.00"))
            .transactionDate(LocalDate.of(2026, 3, 15))
            .matchStatus(MatchStatus.UNMATCHED)
            .validFrom(baseTime)
            .systemFrom(baseTime)
            .build());

        // Simulate failover to a 2-second-ahead replica
        Instant forwardSkewed = baseTime.plusSeconds(2);
        when(clock.instant()).thenReturn(forwardSkewed);

        Transaction corrected = correctionService.correctTransaction(
            logicalTxId, new BigDecimal("5500.00"), null, null,
            "Forward skew correction", "checker-1");

        // Forward skew: defensively bounded = MAX(clock, old.systemFrom+1ms)
        // clock = baseTime+2s, old.systemFrom+1ms = baseTime+1ms
        // MAX = baseTime+2s (clock is ahead, which is fine)
        assertThat(corrected.getSystemFrom()).isEqualTo(forwardSkewed);
        assertThat(corrected.getSystemFrom()).isAfter(baseTime);
    }

    @Test
    @DisplayName("T8.3: 2-second backward skew — defensive bounding prevents GiST EXCLUDE crash")
    void backwardSkew_defensiveBounding() {
        Instant baseTime = Instant.parse("2026-03-15T10:00:05Z");
        when(clock.instant()).thenReturn(baseTime);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);

        UUID logicalTxId = UUID.randomUUID();
        Transaction original = transactionRepository.save(Transaction.builder()
            .logicalTransactionId(logicalTxId)
            .batch(batch)
            .sourceType("BANK")
            .transactionRef("BCDR-BWD-001")
            .amount(new BigDecimal("5000.00"))
            .transactionDate(LocalDate.of(2026, 3, 15))
            .matchStatus(MatchStatus.UNMATCHED)
            .validFrom(baseTime)
            .systemFrom(baseTime)
            .build());

        // Simulate failover to a 2-second-BEHIND replica
        // clock.instant() = 10:00:03, but old.systemFrom = 10:00:05
        // Without defensive bounding: system_from = 10:00:03, which creates
        // overlapping range [10:00:03, ∞) vs closed [10:00:05, <closed_time>)
        // → GiST EXCLUDE constraint violation!
        Instant backwardSkewed = baseTime.minusSeconds(2);
        when(clock.instant()).thenReturn(backwardSkewed);

        // With defensive bounding: MAX(10:00:03, 10:00:05.001) = 10:00:05.001
        Transaction corrected = correctionService.correctTransaction(
            logicalTxId, new BigDecimal("5500.00"), null, null,
            "Backward skew correction", "checker-1");

        // Assert defensive bounding was applied
        assertThat(corrected.getSystemFrom())
            .isAfterOrEqualTo(original.getSystemFrom().plusMillis(1));

        // Assert NO DataIntegrityViolationException was thrown (test passes)

        // Verify time-travel still works correctly
        List<HistoricalTransaction> history =
            historicalTransactionRepository.findByLogicalTransactionIdOrderBySystemFromDesc(logicalTxId);
        assertThat(history).hasSize(2);

        // Verify chronological ordering is preserved despite backward clock
        assertThat(history.get(0).getSystemFrom()).isAfter(history.get(1).getSystemFrom());
    }
}
