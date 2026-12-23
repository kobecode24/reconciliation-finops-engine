package com.finops.worker.controller;

import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.TransactionRepository;
import com.finops.worker.service.SeparationOfDutiesValidator;
import com.finops.worker.config.SecurityConfig;
import io.temporal.client.WorkflowClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Security slice tests for {@link TransactionReviewController}.
 *
 * <p>Uses {@code @WebMvcTest} with real security filters — validates JWT RBAC
 * enforcement for the Maker/Checker four-eyes principle (SOX 404).
 *
 * <p>Test IDs map to plan spec:
 * <ul>
 *   <li>T3.1: CHECKER role → 200 OK</li>
 *   <li>T3.2: MAKER role (no CHECKER) → 403 Forbidden</li>
 *   <li>T3.3: No authentication → 401 Unauthorized</li>
 *   <li>T3.4: Reject without rationale → 400 Bad Request</li>
 *   <li>T3.5: Uploader == reviewer → AccessDeniedException (SoD)</li>
 * </ul>
 */
@WebMvcTest(TransactionReviewController.class)
@Import(SecurityConfig.class)
class TransactionReviewControllerSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TransactionRepository transactionRepository;

    @MockitoBean
    private WorkflowClient workflowClient;

    @MockitoBean
    private SeparationOfDutiesValidator sodValidator;

    private static final UUID TX_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    @Test
    @DisplayName("T3.1: POST /approve with CHECKER role → 200 OK")
    void approveWithCheckerRole_returns200() throws Exception {
        Transaction tx = buildTestTransaction();
        when(transactionRepository.findById(TX_ID)).thenReturn(Optional.of(tx));

        // Mock the Temporal signal workflow stub
        var workflowStub = mock(com.finops.worker.workflow.ReconciliationWorkflow.class);
        when(workflowClient.newWorkflowStub(any(Class.class), anyString()))
            .thenReturn(workflowStub);

        mockMvc.perform(post("/api/v1/review/{txId}/approve", TX_ID)
                .with(jwt()
                    .jwt(j -> j
                        .subject("checker-user-1")
                        .claim("realm_access", java.util.Map.of(
                            "roles", java.util.List.of("finops-checker"))))
                    .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_CHECKER")))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"rationale": "Matches bank statement", "reviewerId": "checker-user-1"}
                    """))
            .andExpect(status().isOk());
    }

    @Test
    @DisplayName("T3.2: POST /approve with MAKER role (no CHECKER) → 403 Forbidden")
    void approveWithMakerRole_returns403() throws Exception {
        mockMvc.perform(post("/api/v1/review/{txId}/approve", TX_ID)
                .with(jwt()
                    .jwt(j -> j
                        .subject("maker-user-1")
                        .claim("realm_access", java.util.Map.of(
                            "roles", java.util.List.of("finops-maker"))))
                    .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_MAKER")))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"rationale": "Attempting unauthorized approval"}
                    """))
            .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("T3.3: POST /approve with no authentication → 401 Unauthorized")
    void approveWithNoAuth_returns401() throws Exception {
        mockMvc.perform(post("/api/v1/review/{txId}/approve", TX_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"rationale": "Unauthenticated attempt"}
                    """))
            .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("T3.4: POST /reject without rationale → 400 Bad Request")
    void rejectWithoutRationale_returns400() throws Exception {
        Transaction tx = buildTestTransaction();
        when(transactionRepository.findById(TX_ID)).thenReturn(Optional.of(tx));

        mockMvc.perform(post("/api/v1/review/{txId}/reject", TX_ID)
                .with(jwt()
                    .jwt(j -> j
                        .subject("checker-user-1")
                        .claim("realm_access", java.util.Map.of(
                            "roles", java.util.List.of("finops-checker"))))
                    .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_CHECKER")))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"rationale": null}
                    """))
            .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("T3.5: POST /approve where uploader == reviewer → 403 via SoD")
    void approveWhereUploaderIsReviewer_throwsSoD() throws Exception {
        Transaction tx = buildTestTransaction();
        tx.setUploadedBy("same-user-id");
        when(transactionRepository.findById(TX_ID)).thenReturn(Optional.of(tx));

        // SoD validator should throw when uploader == reviewer
        doThrow(new org.springframework.security.access.AccessDeniedException(
                "SoD violation: uploader cannot be reviewer"))
            .when(sodValidator).validateReviewer("same-user-id", "same-user-id");

        mockMvc.perform(post("/api/v1/review/{txId}/approve", TX_ID)
                .with(jwt()
                    .jwt(j -> j
                        .subject("same-user-id")
                        .claim("realm_access", java.util.Map.of(
                            "roles", java.util.List.of("finops-checker"))))
                    .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_CHECKER")))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"rationale": "Self-approval attempt", "reviewerId": "same-user-id"}
                    """))
            .andExpect(status().isForbidden());
    }

    private Transaction buildTestTransaction() {
        var batch = mock(com.finops.worker.domain.entity.ReconciliationBatch.class);
        when(batch.getId()).thenReturn(UUID.randomUUID());

        return Transaction.builder()
            .rowId(TX_ID)
            .transactionRef("SWIFT-001")
            .amount(new BigDecimal("5000.00"))
            .currency("USD")
            .matchStatus(MatchStatus.AI_SUGGESTED)
            .matchConfidence(new BigDecimal("92.50"))
            .uploadedBy("analyst-uploader")
            .batch(batch)
            .build();
    }

    @Test
    @DisplayName("T3.6: bulk-approve skips the reviewer's own uploads and passes on the reviewer's identity")
    void bulkApproveEnforcesSoD() throws Exception {
        Transaction own = buildTestTransaction();
        own.setRowId(UUID.randomUUID());
        own.setUploadedBy("checker-user-1");
        Transaction other = buildTestTransaction();
        when(transactionRepository.findByMatchStatus(any(), any()))
            .thenReturn(new org.springframework.data.domain.PageImpl<>(java.util.List.of(own, other)));
        doThrow(new org.springframework.security.access.AccessDeniedException("SoD"))
            .when(sodValidator).validateReviewer("checker-user-1", "checker-user-1");
        var workflowStub = mock(com.finops.worker.workflow.ReconciliationWorkflow.class);
        when(workflowClient.newWorkflowStub(any(Class.class), anyString())).thenReturn(workflowStub);

        mockMvc.perform(post("/api/v1/review/bulk-approve")
                .with(jwt()
                    .jwt(j -> j.subject("checker-user-1"))
                    .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_CHECKER")))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"minConfidencePercent": 80, "rationale": "ok"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.approvedCount").value(1))
            .andExpect(jsonPath("$.eligibleCount").value(2));

        verify(workflowStub).reviewDecision(eq(TX_ID.toString()), eq("APPROVED"), anyString(), eq("checker-user-1"));
        verifyNoMoreInteractions(workflowStub);
    }
}
