package com.finops.worker.workflow;

import com.finops.worker.domain.dto.AISuggestion;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.TransactionRepository;
import com.finops.worker.service.AIExceptionAnalyzer;
import io.temporal.activity.Activity;
import io.temporal.activity.ActivityExecutionContext;
import io.temporal.client.ActivityCompletionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Unit tests for the {@code analyzeAnomalies} activity — validates the
 * AI pipeline's feature flags, materiality filtering, confidence gating,
 * heartbeating, and the CRITICAL bifurcated exception handling.
 *
 * <p><strong>Correction #15 (Test #7):</strong> This test class contains the
 * single most important safety test in the entire suite:
 * {@code shouldRethrowActivityCompletionException}. If this test fails,
 * Temporal cancellation is broken → zombie GPU processes → VRAM leak on RTX 2060.
 *
 * <p>Uses {@link MockedStatic}&lt;Activity&gt; to intercept the static
 * {@code Activity.getExecutionContext()} call and simulate Temporal's
 * cooperative cancellation mechanism.
 */
@ExtendWith(MockitoExtension.class)
class AnalyzeAnomaliesActivityTest {

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private AIExceptionAnalyzer aiExceptionAnalyzer;

    @Mock
    private ActivityExecutionContext activityExecutionContext;

    private MockedStatic<Activity> mockedActivity;

    private ReconciliationActivitiesImpl impl;

    // Test fixtures
    private UUID batchId;
    private String batchIdStr;
    private List<Transaction> unmatchedList;
    private List<Transaction> candidatesList;

    @BeforeEach
    void setUp() throws Exception {
        batchId = UUID.randomUUID();
        batchIdStr = batchId.toString();

        // Create the implementation with mocked dependencies
        // ReconciliationActivitiesImpl requires many deps; we inject only what analyzeAnomalies needs
        impl = createActivityImpl(true, Optional.of(aiExceptionAnalyzer));

        // Setup test transactions
        Transaction tx1 = Transaction.builder()
                .rowId(UUID.randomUUID())
                .sourceType("BANK")
                .transactionRef("SWIFT-001")
                .amount(new BigDecimal("5000.00"))
                .transactionDate(LocalDate.of(2026, 3, 1))
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        Transaction tx2 = Transaction.builder()
                .rowId(UUID.randomUUID())
                .sourceType("BANK")
                .transactionRef("SWIFT-002")
                .amount(new BigDecimal("3000.00"))
                .transactionDate(LocalDate.of(2026, 3, 2))
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        Transaction candidate = Transaction.builder()
                .rowId(UUID.randomUUID())
                .sourceType("ERP")
                .transactionRef("INV-001")
                .amount(new BigDecimal("5000.00"))
                .transactionDate(LocalDate.of(2026, 2, 28))
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        unmatchedList = List.of(tx1, tx2);
        candidatesList = List.of(candidate, tx1, tx2);

        // Mock Activity.getExecutionContext() — static method
        mockedActivity = mockStatic(Activity.class);
        mockedActivity.when(Activity::getExecutionContext).thenReturn(activityExecutionContext);
    }

    @AfterEach
    void tearDown() {
        mockedActivity.close();
    }

    // ── Feature Flag & Guard Tests ───────────────────────────────────

    @Test
    @DisplayName("should return 0 when AI is disabled via feature flag")
    void shouldReturnZeroWhenAIDisabled() throws Exception {
        ReconciliationActivitiesImpl disabledImpl =
                createActivityImpl(false, Optional.of(aiExceptionAnalyzer));

        int result = disabledImpl.analyzeAnomalies(batchIdStr);

        assertThat(result).isZero();
        verifyNoInteractions(transactionRepository);
        verifyNoInteractions(aiExceptionAnalyzer);
    }

    @Test
    @DisplayName("should return 0 when analyzer Optional is empty")
    void shouldReturnZeroWhenAnalyzerAbsent() throws Exception {
        ReconciliationActivitiesImpl noAnalyzerImpl =
                createActivityImpl(true, Optional.empty());

        int result = noAnalyzerImpl.analyzeAnomalies(batchIdStr);

        assertThat(result).isZero();
        verifyNoInteractions(transactionRepository);
    }

    // ── Materiality Threshold (Correction #8) ────────────────────────

    @Test
    @DisplayName("should call findTopUnmatchedByAmount with materiality threshold (Correction #8)")
    void shouldCallFindTopUnmatchedWithMateriality() {
        when(transactionRepository.findTopUnmatchedByAmount(
                eq(batchId), any(BigDecimal.class), any(PageRequest.class)))
                .thenReturn(List.of());
        when(transactionRepository.findByBatchIdAndMatchStatus(batchId, MatchStatus.UNMATCHED))
                .thenReturn(List.of());

        impl.analyzeAnomalies(batchIdStr);

        verify(transactionRepository).findTopUnmatchedByAmount(
                eq(batchId),
                eq(new BigDecimal("50.00")),  // min materiality threshold
                any(PageRequest.class));
    }

    // ── Confidence Threshold ─────────────────────────────────────────

    @Test
    @DisplayName("should save AI_SUGGESTED when confidence >= 60")
    void shouldSaveAISuggestedAboveThreshold() {
        AISuggestion highConfidence = new AISuggestion(
                "match-id", 85.5, "Clear amount match", "INV-001", false, null);

        setupStandardMocks();
        when(aiExceptionAnalyzer.analyze(any(), any()))
                .thenReturn(Optional.of(highConfidence))
                .thenReturn(Optional.empty());

        int result = impl.analyzeAnomalies(batchIdStr);

        assertThat(result).isEqualTo(1);
        verify(transactionRepository).save(argThat(tx ->
                tx.getMatchStatus() == MatchStatus.AI_SUGGESTED
                        && tx.getAiReasoning().equals("Clear amount match")
        ));
    }

    @Test
    @DisplayName("should NOT save when confidence < 60 (threshold rejection)")
    void shouldNotSaveBelowConfidenceThreshold() {
        AISuggestion lowConfidence = new AISuggestion(
                "match-id", 59.9, "Weak match", "INV-001", false, null);

        setupStandardMocks();
        when(aiExceptionAnalyzer.analyze(any(), any()))
                .thenReturn(Optional.of(lowConfidence));

        int result = impl.analyzeAnomalies(batchIdStr);

        assertThat(result).isZero();
        verify(transactionRepository, never()).save(any());
    }

    // ── Heartbeating ─────────────────────────────────────────────────

    @Test
    @DisplayName("should heartbeat once per transaction in the batch")
    void shouldHeartbeatPerTransaction() {
        setupStandardMocks();
        when(aiExceptionAnalyzer.analyze(any(), any()))
                .thenReturn(Optional.empty());

        impl.analyzeAnomalies(batchIdStr);

        // Heartbeat called once per transaction in unmatchedList (2 transactions)
        verify(activityExecutionContext, times(unmatchedList.size())).heartbeat(any());
    }

    // ── CRITICAL: Correction #15 — Bifurcated Exception Handling ─────

    @Test
    @DisplayName("CRITICAL: should RETHROW ActivityCompletionException (Correction #15 — prevents zombie GPU)")
    void shouldRethrowActivityCompletionException() {
        setupStandardMocks();

        // Simulate Temporal cancellation on the FIRST heartbeat
        // ActivityCompletionException has a protected constructor — use mock()
        doThrow(mock(ActivityCompletionException.class))
                .when(activityExecutionContext).heartbeat(any());

        // The exception MUST propagate — if swallowed, zombie GPU processes leak VRAM
        assertThatThrownBy(() -> impl.analyzeAnomalies(batchIdStr))
                .isInstanceOf(ActivityCompletionException.class);

        // AI analyzer should NOT have been called (heartbeat precedes it in the loop)
        verifyNoInteractions(aiExceptionAnalyzer);
    }

    // ── Fail-Open (Non-Fatal Errors) ─────────────────────────────────

    @Test
    @DisplayName("should continue to next transaction on generic exception (fail-open)")
    void shouldContinueOnGenericException() {
        AISuggestion goodSuggestion = new AISuggestion(
                "match-id", 75.0, "Match found", "INV-001", false, null);

        setupStandardMocks();

        // First call throws, second succeeds
        when(aiExceptionAnalyzer.analyze(any(), any()))
                .thenThrow(new RuntimeException("Ollama timeout"))
                .thenReturn(Optional.of(goodSuggestion));

        int result = impl.analyzeAnomalies(batchIdStr);

        // Should still process the second transaction successfully
        assertThat(result).isEqualTo(1);
    }

    // ── Helper Methods ───────────────────────────────────────────────

    private void setupStandardMocks() {
        when(transactionRepository.findTopUnmatchedByAmount(
                eq(batchId), any(BigDecimal.class), any(PageRequest.class)))
                .thenReturn(unmatchedList);
        when(transactionRepository.findByBatchIdAndMatchStatus(batchId, MatchStatus.UNMATCHED))
                .thenReturn(candidatesList);
    }

    /**
     * Creates a ReconciliationActivitiesImpl with only the AI-related fields set.
     * Uses reflection to inject @Value fields since this is a pure unit test.
     */
    private ReconciliationActivitiesImpl createActivityImpl(
            boolean aiEnabled, Optional<AIExceptionAnalyzer> analyzer) throws Exception {

        // Minimal constructor — non-AI deps can be null since analyzeAnomalies doesn't use them
        ReconciliationActivitiesImpl instance = new ReconciliationActivitiesImpl(
                null,  // batchRepository (unused by analyzeAnomalies)
                transactionRepository,
                null,  // outboxRepository (unused by analyzeAnomalies)
                null,  // fileProcessingService (unused by analyzeAnomalies)
                null,  // matchingEngine (unused by analyzeAnomalies)
                null,  // transactionTemplate (unused by analyzeAnomalies)
                null,  // transactionBatchWriter (unused by analyzeAnomalies)
                analyzer
        );

        // Set @Value fields via reflection
        setField(instance, "aiEnabled", aiEnabled);
        setField(instance, "maxUnmatchedPerBatch", 100);
        setField(instance, "minMaterialityAmount", new BigDecimal("50.00"));
        setField(instance, "aiModelVersion", "qwen3:4b");

        return instance;
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        var field = ReconciliationActivitiesImpl.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }
}
