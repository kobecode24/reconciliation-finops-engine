package com.finops.worker.service;

import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.TransactionRepository;
import com.finops.worker.service.matching.ExactMatchStrategy;
import com.finops.worker.service.matching.MatchStrategy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for MatchingEngine — validates the in-memory HashMap matching architecture.
 *
 * <p><strong>Change 37:</strong> Synchronized tests to match the current HashMap-based
 * matching logic (Change 17). Previous tests mocked {@code findByAmountAndTransactionDateAndSourceTypeNot}
 * which is no longer called — the engine now uses a single
 * {@code findByBatchIdAndMatchStatus()} bulk fetch + HashMap lookup.
 *
 * <p>Key validations:
 * <ul>
 *   <li>Single bulk fetch via {@code findByBatchIdAndMatchStatus()}</li>
 *   <li>BigDecimal scale normalization (150.50 vs 150.5 must match)</li>
 *   <li>Same sourceType rejection</li>
 *   <li>{@code saveAll()} batch save instead of individual {@code save()}</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class MatchingEngineTest {

    @Mock
    private TransactionRepository transactionRepository;

    @Captor
    private ArgumentCaptor<List<Transaction>> saveAllCaptor;

    private MatchingEngine matchingEngine;

    private UUID batchId;

    @BeforeEach
    void setUp() {
        batchId = UUID.randomUUID();
        // Inject ExactMatchStrategy — same logic as the original MatchingEngine
        List<MatchStrategy> strategies = List.of(new ExactMatchStrategy());
        matchingEngine = new MatchingEngine(transactionRepository, strategies);
    }

    @Test
    @DisplayName("should match two transactions with same amount and date but different source (HashMap path)")
    void shouldMatchByAmountAndDate() {
        // Arrange — both transactions in a single bulk fetch
        Transaction tx1 = Transaction.builder()
                .rowId(UUID.randomUUID())
                .sourceType("BANK")
                .amount(new BigDecimal("1500.0000"))
                .transactionDate(LocalDate.of(2026, 3, 1))
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        Transaction tx2 = Transaction.builder()
                .rowId(UUID.randomUUID())
                .sourceType("ERP")
                .amount(new BigDecimal("1500.0000"))
                .transactionDate(LocalDate.of(2026, 3, 1))
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        // Single bulk fetch — the ONLY repository call expected for matching
        when(transactionRepository.findByBatchIdAndMatchStatus(batchId, MatchStatus.UNMATCHED))
                .thenReturn(List.of(tx1, tx2));

        // Act
        int matches = matchingEngine.matchTransactions(batchId);

        // Assert
        assertThat(matches).isEqualTo(1);
        assertThat(tx1.getMatchStatus()).isEqualTo(MatchStatus.MATCHED);
        assertThat(tx2.getMatchStatus()).isEqualTo(MatchStatus.MATCHED);
        assertThat(tx1.getMatchedWithId()).isEqualTo(tx2.getRowId());
        assertThat(tx2.getMatchedWithId()).isEqualTo(tx1.getRowId());
        assertThat(tx1.getMatchConfidence()).isGreaterThanOrEqualTo(new BigDecimal("95.00"));

        // Verify batch save (saveAll), NOT individual save() calls
        verify(transactionRepository).saveAll(saveAllCaptor.capture());
        List<Transaction> saved = saveAllCaptor.getValue();
        assertThat(saved).hasSize(2).containsExactlyInAnyOrder(tx1, tx2);

        // Verify the old N+1 pattern is NEVER called
        verify(transactionRepository, never())
                .findByAmountAndTransactionDateAndSourceTypeNot(any(), any(), any());
    }

    @Test
    @DisplayName("should match transactions with different BigDecimal scales (150.50 vs 150.5)")
    void shouldMatchDespiteScaleDifference() {
        // BigDecimal Hash Trap — 150.50 (scale=2) vs 150.5 (scale=1)
        // Without stripTrailingZeros(), these hash to DIFFERENT HashMap buckets
        Transaction tx1 = Transaction.builder()
                .rowId(UUID.randomUUID())
                .sourceType("BANK")
                .amount(new BigDecimal("150.50"))  // scale=2
                .transactionDate(LocalDate.of(2026, 3, 1))
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        Transaction tx2 = Transaction.builder()
                .rowId(UUID.randomUUID())
                .sourceType("ERP")
                .amount(new BigDecimal("150.5"))   // scale=1 — must still match!
                .transactionDate(LocalDate.of(2026, 3, 1))
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        when(transactionRepository.findByBatchIdAndMatchStatus(batchId, MatchStatus.UNMATCHED))
                .thenReturn(List.of(tx1, tx2));

        int matches = matchingEngine.matchTransactions(batchId);

        assertThat(matches).isEqualTo(1);
        assertThat(tx1.getMatchStatus()).isEqualTo(MatchStatus.MATCHED);
        assertThat(tx2.getMatchStatus()).isEqualTo(MatchStatus.MATCHED);
    }

    @Test
    @DisplayName("should NOT match transactions with same source type")
    void shouldRejectSameSourceType() {
        Transaction tx1 = Transaction.builder()
                .rowId(UUID.randomUUID())
                .sourceType("BANK")  // Same source type
                .amount(new BigDecimal("1500.0000"))
                .transactionDate(LocalDate.of(2026, 3, 1))
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        Transaction tx2 = Transaction.builder()
                .rowId(UUID.randomUUID())
                .sourceType("BANK")  // Same source type — should NOT match
                .amount(new BigDecimal("1500.0000"))
                .transactionDate(LocalDate.of(2026, 3, 1))
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        when(transactionRepository.findByBatchIdAndMatchStatus(batchId, MatchStatus.UNMATCHED))
                .thenReturn(List.of(tx1, tx2));

        int matches = matchingEngine.matchTransactions(batchId);

        assertThat(matches).isEqualTo(0);
        assertThat(tx1.getMatchStatus()).isEqualTo(MatchStatus.UNMATCHED);
        assertThat(tx2.getMatchStatus()).isEqualTo(MatchStatus.UNMATCHED);
        verify(transactionRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("should return 0 when no matches found")
    void shouldReturnZeroWhenNoMatches() {
        Transaction tx1 = Transaction.builder()
                .rowId(UUID.randomUUID())
                .sourceType("BANK")
                .amount(new BigDecimal("1500.0000"))
                .transactionDate(LocalDate.of(2026, 3, 1))
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        // Only one transaction — no candidate with different sourceType
        when(transactionRepository.findByBatchIdAndMatchStatus(batchId, MatchStatus.UNMATCHED))
                .thenReturn(List.of(tx1));

        int matches = matchingEngine.matchTransactions(batchId);

        assertThat(matches).isEqualTo(0);
        assertThat(tx1.getMatchStatus()).isEqualTo(MatchStatus.UNMATCHED);
    }

    @Test
    @DisplayName("should award bonus confidence for matching counterparty")
    void shouldAwardCounterpartyBonus() {
        Transaction tx1 = Transaction.builder()
                .rowId(UUID.randomUUID())
                .sourceType("BANK")
                .amount(new BigDecimal("500.0000"))
                .transactionDate(LocalDate.of(2026, 3, 1))
                .counterparty("ACME Corp")
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        Transaction tx2 = Transaction.builder()
                .rowId(UUID.randomUUID())
                .sourceType("ERP")
                .amount(new BigDecimal("500.0000"))
                .transactionDate(LocalDate.of(2026, 3, 1))
                .counterparty("ACME Corp")
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        when(transactionRepository.findByBatchIdAndMatchStatus(batchId, MatchStatus.UNMATCHED))
                .thenReturn(List.of(tx1, tx2));

        matchingEngine.matchTransactions(batchId);

        // 95 base + 3 counterparty = 98
        assertThat(tx1.getMatchConfidence()).isEqualTo(new BigDecimal("98.00"));
    }

    @Test
    @DisplayName("should handle empty unmatched list gracefully")
    void shouldHandleEmptyList() {
        when(transactionRepository.findByBatchIdAndMatchStatus(batchId, MatchStatus.UNMATCHED))
                .thenReturn(List.of());

        int matches = matchingEngine.matchTransactions(batchId);

        assertThat(matches).isEqualTo(0);
        verify(transactionRepository, never()).saveAll(any());
        verify(transactionRepository, never()).save(any());
    }
}
