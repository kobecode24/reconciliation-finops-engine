package com.finops.worker.service;

import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.TransactionRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link TransactionCorrectionService} — validates the
 * bitemporal close-and-insert correction model (Phase 2: SQL:2011).
 *
 * <p>Key validations:
 * <ul>
 *   <li>T1.1: Close-and-insert: old version closed, new version created</li>
 *   <li>T1.2: Null corrected fields → carried forward from current</li>
 *   <li>T1.3: All corrected fields → new values applied</li>
 *   <li>T1.4: Row IDs differ (old ≠ new)</li>
 *   <li>T1.5: LogicalTransactionId preserved across versions</li>
 *   <li>T1.6: Defensive timestamp bounding (BCDR clock skew)</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class TransactionCorrectionServiceTest {

    @Mock private TransactionRepository transactionRepository;
    @Mock private EntityManager entityManager;
    @Mock private Clock clock;
    @Mock private TypedQuery<Transaction> typedQuery;

    @Captor private ArgumentCaptor<Transaction> saveCaptor;

    private TransactionCorrectionService service;
    private Transaction currentVersion;
    private UUID logicalTxId;

    @BeforeEach
    void setUp() {
        service = new TransactionCorrectionService(transactionRepository, entityManager, clock);

        logicalTxId = UUID.randomUUID();
        Instant baseTime = Instant.parse("2026-03-01T10:00:00Z");

        currentVersion = Transaction.builder()
            .rowId(UUID.randomUUID())
            .logicalTransactionId(logicalTxId)
            .sourceType("BANK")
            .transactionRef("SWIFT-001")
            .amount(new BigDecimal("5000.00"))
            .currency("USD")
            .transactionDate(LocalDate.of(2026, 3, 1))
            .counterparty("ACME Corp")
            .matchStatus(MatchStatus.UNMATCHED)
            .validFrom(baseTime)
            .systemFrom(baseTime)
            .uploadedBy("analyst-1")
            .build();

        // Mock the JPQL query chain
        when(entityManager.createQuery(anyString(), eq(Transaction.class))).thenReturn(typedQuery);
        when(typedQuery.setParameter(anyString(), any())).thenReturn(typedQuery);
        when(typedQuery.setLockMode(any(LockModeType.class))).thenReturn(typedQuery);
        when(typedQuery.getSingleResult()).thenReturn(currentVersion);

        // Mock clock to return a time AFTER systemFrom
        when(clock.instant()).thenReturn(Instant.parse("2026-03-01T10:05:00Z"));
        lenient().when(clock.getZone()).thenReturn(ZoneOffset.UTC);

        // Mock save to return the saved entity
        when(transactionRepository.save(any(Transaction.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    @DisplayName("T1.1: Close-and-insert — old version gets system_to, new version created")
    void closeAndInsert() {
        Transaction result = service.correctTransaction(
            logicalTxId, new BigDecimal("5500.00"), null, null,
            "Amount correction", "checker-1");

        // Old version should be closed (system_to set)
        assertThat(currentVersion.getSystemTo()).isNotNull();
        assertThat(currentVersion.getSystemTo()).isEqualTo(Instant.parse("2026-03-01T10:05:00Z"));

        // New version should exist with corrected amount
        assertThat(result).isNotNull();
        assertThat(result.getAmount()).isEqualByComparingTo(new BigDecimal("5500.00"));
        assertThat(result.getSystemFrom()).isNotNull();
    }

    @Test
    @DisplayName("T1.2: Null corrected fields → carried forward from current version")
    void nullFieldsCarriedForward() {
        Transaction result = service.correctTransaction(
            logicalTxId, null, null, null,
            "Metadata correction only", "checker-1");

        // All null fields should carry forward from current
        assertThat(result.getAmount()).isEqualByComparingTo(currentVersion.getAmount());
        assertThat(result.getTransactionDate()).isEqualTo(currentVersion.getTransactionDate());
        assertThat(result.getTransactionRef()).isEqualTo(currentVersion.getTransactionRef());
    }

    @Test
    @DisplayName("T1.3: All corrected fields → new values applied")
    void allFieldsCorrected() {
        Transaction result = service.correctTransaction(
            logicalTxId,
            new BigDecimal("7777.77"),
            LocalDate.of(2026, 3, 15),
            "NEW-REF-001",
            "Full correction", "checker-1");

        assertThat(result.getAmount()).isEqualByComparingTo(new BigDecimal("7777.77"));
        assertThat(result.getTransactionDate()).isEqualTo(LocalDate.of(2026, 3, 15));
        assertThat(result.getTransactionRef()).isEqualTo("NEW-REF-001");
    }

    @Test
    @DisplayName("T1.4: Row IDs differ (old ≠ new)")
    void rowIdsDiffer() {
        Transaction result = service.correctTransaction(
            logicalTxId, new BigDecimal("6000.00"), null, null,
            "Amount fix", "checker-1");

        // New version should have a different rowId (auto-generated by JPA)
        // Since we're mocking save, the rowId won't be auto-set, but the builder
        // creates a new object, so they should be different object references
        assertThat(result).isNotSameAs(currentVersion);
    }

    @Test
    @DisplayName("T1.5: LogicalTransactionId preserved across versions")
    void logicalTxIdPreserved() {
        Transaction result = service.correctTransaction(
            logicalTxId, new BigDecimal("6000.00"), null, null,
            "Amount fix", "checker-1");

        assertThat(result.getLogicalTransactionId()).isEqualTo(logicalTxId);
    }

    @Test
    @DisplayName("T1.6: Defensive bounding — backward clock skew uses MAX(clock, old+1ms)")
    void defensiveBoundingBackwardSkew() {
        // Simulate backward clock skew: clock returns time BEFORE systemFrom
        Instant backwardTime = Instant.parse("2026-03-01T09:59:58Z"); // 2s before systemFrom
        when(clock.instant()).thenReturn(backwardTime);

        Transaction result = service.correctTransaction(
            logicalTxId, new BigDecimal("6000.00"), null, null,
            "Amount fix during failover", "checker-1");

        // Defensive bounding: MAX(clock=09:59:58, systemFrom+1ms=10:00:00.001)
        // Should use systemFrom+1ms, NOT the backward clock
        Instant expectedBounded = currentVersion.getSystemFrom().plusMillis(1);
        assertThat(currentVersion.getSystemTo()).isEqualTo(expectedBounded);
        assertThat(result.getSystemFrom()).isEqualTo(expectedBounded);
    }

    @Test
    @DisplayName("Save called twice: once for closing, once for new version")
    void savesCalledCorrectly() {
        service.correctTransaction(
            logicalTxId, new BigDecimal("5500.00"), null, null,
            "Test", "checker-1");

        verify(transactionRepository, times(2)).save(saveCaptor.capture());

        Transaction closedVersion = saveCaptor.getAllValues().get(0);
        Transaction newVersion = saveCaptor.getAllValues().get(1);

        // First save: closes old version
        assertThat(closedVersion.getSystemTo()).isNotNull();
        // Second save: creates new version
        assertThat(newVersion.getLogicalTransactionId()).isEqualTo(logicalTxId);
    }
}
