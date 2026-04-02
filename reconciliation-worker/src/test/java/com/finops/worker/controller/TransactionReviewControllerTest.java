package com.finops.worker.controller;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.TransactionRepository;
import com.finops.worker.service.SeparationOfDutiesValidator;
import com.finops.worker.workflow.ReconciliationWorkflow;
import io.temporal.client.WorkflowClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Layer 2 controller test for {@link TransactionReviewController} — HITL review endpoints.
 *
 * <p><strong>Refinement #9:</strong> @AutoConfigureMockMvc(addFilters = false) proactive
 * guard for future Keycloak integration.
 */
@WebMvcTest(TransactionReviewController.class)
@AutoConfigureMockMvc(addFilters = false)  // Refinement #9
@DisplayName("TransactionReviewController — HITL Review Endpoints")
class TransactionReviewControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TransactionRepository transactionRepository;

    @MockitoBean
    private WorkflowClient workflowClient;

    @MockitoBean
    private SeparationOfDutiesValidator sodValidator;

    // ── GET Endpoints ───────────────────────────────────────────────

    @Test
    @DisplayName("GET /api/v1/review/pending → 200 with paginated results")
    void testGetPendingReviews() throws Exception {
        when(transactionRepository.findByMatchStatus(eq(MatchStatus.AI_SUGGESTED), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        mockMvc.perform(get("/api/v1/review/pending"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray());
    }

    @Test
    @DisplayName("GET /api/v1/review/{txId} → 200 when found")
    void testGetTransactionById() throws Exception {
        UUID txId = UUID.randomUUID();
        Transaction tx = buildTestTransaction(txId);

        when(transactionRepository.findById(txId)).thenReturn(Optional.of(tx));

        mockMvc.perform(get("/api/v1/review/{txId}", txId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transactionRef").value("REF-001"));
    }

    @Test
    @DisplayName("GET /api/v1/review/{txId} → 404 when not found")
    void testGetTransactionNotFound() throws Exception {
        UUID txId = UUID.randomUUID();
        when(transactionRepository.findById(txId)).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/v1/review/{txId}", txId))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("GET /api/v1/review/count → returns pending count")
    void testGetPendingCount() throws Exception {
        when(transactionRepository.countByMatchStatus(MatchStatus.AI_SUGGESTED)).thenReturn(42L);

        mockMvc.perform(get("/api/v1/review/count"))
                .andExpect(status().isOk())
                .andExpect(content().string("42"));
    }

    // ── POST Endpoints ──────────────────────────────────────────────

    @Test
    @DisplayName("POST /api/v1/review/{txId}/reject → 400 when no rationale")
    void testRejectWithoutRationale() throws Exception {
        UUID txId = UUID.randomUUID();
        Transaction tx = buildTestTransaction(txId);
        when(transactionRepository.findById(txId)).thenReturn(Optional.of(tx));

        mockMvc.perform(post("/api/v1/review/{txId}/reject", txId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rationale\": \"\", \"reviewerId\": \"analyst-1\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("POST /api/v1/review/bulk-approve → 400 for out-of-range confidence")
    void testBulkApproveInvalidConfidence() throws Exception {
        mockMvc.perform(post("/api/v1/review/bulk-approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minConfidencePercent\": 150, \"rationale\": \"looks good\"}"))
                .andExpect(status().isBadRequest());
    }

    // ── Helper ──────────────────────────────────────────────────────

    private Transaction buildTestTransaction(UUID txId) {
        ReconciliationBatch batch = mock(ReconciliationBatch.class);
        when(batch.getId()).thenReturn(UUID.randomUUID());

        return Transaction.builder()
                .rowId(txId)
                .transactionRef("REF-001")
                .amount(new BigDecimal("500.00"))
                .currency("USD")
                .transactionDate(LocalDate.of(2025, 3, 20))
                .matchStatus(MatchStatus.AI_SUGGESTED)
                .matchConfidence(new BigDecimal("85.5"))
                .batch(batch)
                .build();
    }
}
