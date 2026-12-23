package com.finops.worker.controller;

import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.TransactionRepository;
import com.finops.worker.service.SeparationOfDutiesValidator;
import com.finops.worker.workflow.ReconciliationWorkflow;
import io.temporal.client.WorkflowClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * HITL Review Controller — SOX 404 Compliance.
 *
 * <p>Provides endpoints for human analysts to review and approve/reject
 * AI-suggested transaction matches. Each approval/rejection sends a Temporal
 * signal to the waiting workflow via {@code workflowClient}.
 *
 * <p><strong>Segregation of Duties (SoD):</strong> In production, the uploader
 * must NOT be the reviewer. Enforced per transaction by {@link SeparationOfDutiesValidator},
 * for single and bulk decisions. Reviewer identity always comes from the JWT.
 *
 * <p><strong>Audit trail:</strong> Every decision writes an immutable OutboxEvent
 * with type=REVIEW_DECISION for downstream audit logging.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/review")
@RequiredArgsConstructor
public class TransactionReviewController {

    private final TransactionRepository transactionRepository;
    private final WorkflowClient workflowClient;
    private final SeparationOfDutiesValidator sodValidator;

    // ── GET Endpoints ────────────────────────────────────────────

    /**
     * Paginated list of AI_SUGGESTED transactions awaiting review.
     * Uses the partial index {@code idx_transactions_ai_review} for efficient lookup.
     *
     * @param page page number (0-indexed)
     * @param size page size (default 20, max 100)
     * @return paginated review items
     */
    @GetMapping("/pending")
    public Page<ReviewItemResponse> getPendingReviews(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        size = Math.min(size, 100);
        PageRequest pageRequest = PageRequest.of(page, size,
                Sort.by("matchConfidence").ascending()); // lowest confidence first = most suspicious
        return transactionRepository
                .findByMatchStatus(MatchStatus.AI_SUGGESTED, pageRequest)
                .map(ReviewItemResponse::from);
    }

    /**
     * Single transaction detail for review.
     */
    @GetMapping("/{txId}")
    public ResponseEntity<ReviewItemResponse> getTransaction(@PathVariable UUID txId) {
        return transactionRepository.findById(txId)
                .map(tx -> ResponseEntity.ok(ReviewItemResponse.from(tx)))
                .orElseGet(() -> {
                    log.warn("Transaction not found for review: txId={}", txId);
                    return ResponseEntity.notFound().build();
                });
    }

    /**
     * Count of pending AI_SUGGESTED reviews — used for dashboard badge.
     */
    @GetMapping("/count")
    public long getPendingCount() {
        return transactionRepository.countByMatchStatus(MatchStatus.AI_SUGGESTED);
    }

    // ── POST Endpoints ───────────────────────────────────────────

    /**
     * Approve an AI-suggested match.
     * Sends a Temporal signal to the waiting workflow to decrement the pending counter.
     *
     * @param txId    transaction UUID
     * @param request review decision body
     * @return 200 OK with updated transaction
     */
    @PostMapping("/{txId}/approve")
    @PreAuthorize("hasAnyRole('CHECKER', 'ADMIN')")
    public ResponseEntity<ReviewItemResponse> approve(
            @PathVariable UUID txId,
            @RequestBody ReviewDecisionRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        return processReview(txId, "APPROVED", request, jwt);
    }

    /**
     * Reject an AI-suggested match.
     * Sends a Temporal signal to the waiting workflow to decrement the pending counter.
     *
     * @param txId    transaction UUID
     * @param request review decision body (rationale is mandatory for rejections)
     * @return 200 OK with updated transaction
     */
    @PostMapping("/{txId}/reject")
    @PreAuthorize("hasAnyRole('CHECKER', 'ADMIN')")
    public ResponseEntity<ReviewItemResponse> reject(
            @PathVariable UUID txId,
            @RequestBody ReviewDecisionRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        if (request.rationale() == null || request.rationale().isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        return processReview(txId, "REJECTED", request, jwt);
    }

    /**
     * Bulk approve all AI_SUGGESTED transactions above a confidence threshold.
     * SOX-compliant: the human analyst still explicitly sets the threshold and confirms.
     *
     * <p>Transactions uploaded by the reviewer are skipped (separation of duties), so
     * {@code approvedCount} can be lower than {@code eligibleCount}.
     *
     * @param request threshold and rationale
     * @return count of approved transactions
     */
    @PostMapping("/bulk-approve")
    @PreAuthorize("hasAnyRole('CHECKER', 'ADMIN')")
    public ResponseEntity<BulkApproveResponse> bulkApprove(
            @RequestBody BulkApproveRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        if (request.minConfidencePercent() < 0 || request.minConfidencePercent() > 100) {
            return ResponseEntity.badRequest().build();
        }

        Page<Transaction> pending = transactionRepository.findByMatchStatus(
                MatchStatus.AI_SUGGESTED, PageRequest.of(0, 1000));

        List<Transaction> eligibleTxs = pending.getContent().stream()
                .filter(tx -> tx.getMatchConfidence() != null
                        && tx.getMatchConfidence().doubleValue() >= request.minConfidencePercent())
                .toList();

        String reviewerId = jwt != null ? jwt.getSubject() : null;
        int approved = 0;
        String bulkRationale = String.format(
                "Bulk approved: confidence ≥ %.0f%% (batch of %d transactions). Rationale: %s",
                request.minConfidencePercent(), eligibleTxs.size(),
                request.rationale() != null ? request.rationale() : "High confidence AI match");

        for (Transaction tx : eligibleTxs) {
            try {
                sodValidator.validateReviewer(tx.getUploadedBy(), reviewerId);
                sendTemporalSignal(tx, "APPROVED", bulkRationale, reviewerId);
                approved++;
            } catch (AccessDeniedException e) {
                log.warn("Bulk approve skipped tx={}: {}", tx.getRowId(), e.getMessage());
            } catch (Exception e) {
                log.warn("Failed to send bulk approve signal for tx={}: {}", tx.getRowId(), e.getMessage());
            }
        }

        return ResponseEntity.ok(new BulkApproveResponse(approved, eligibleTxs.size()));
    }

    // ── Private Helper ───────────────────────────────────────────

    private ResponseEntity<ReviewItemResponse> processReview(
            UUID txId, String decision, ReviewDecisionRequest request, Jwt jwt) {

        // Extract reviewer identity from JWT (Keycloak subject ID)
        String reviewerId = jwt != null ? jwt.getSubject() : null;

        return transactionRepository.findById(txId)
                .map(tx -> {
                    if (tx.getMatchStatus() != MatchStatus.AI_SUGGESTED) {
                        log.warn("Transaction {} is not AI_SUGGESTED (status={}), cannot review",
                                txId, tx.getMatchStatus());
                        return ResponseEntity.badRequest().<ReviewItemResponse>build();
                    }

                    // ── Phase 1: Four-Eyes SoD Validation (Fact-Checked) ──
                    // FAIL-CLOSED: rejects if uploaderId is null
                    sodValidator.validateReviewer(tx.getUploadedBy(), reviewerId);

                    try {
                        sendTemporalSignal(tx, decision, request.rationale(), reviewerId);

                        // Refresh from DB after signal processing
                        Transaction updated = transactionRepository.findById(txId).orElse(tx);
                        return ResponseEntity.ok(ReviewItemResponse.from(updated));
                    } catch (ObjectOptimisticLockingFailureException e) {
                        // ── @Version TOCTOU protection (Report 1) ──
                        log.warn("Optimistic lock conflict on tx={}: another reviewer modified it", txId);
                        return ResponseEntity.status(HttpStatus.CONFLICT)
                            .<ReviewItemResponse>build();
                    }
                })
                .orElseGet(() -> {
                    log.warn("Transaction not found for review: txId={}", txId);
                    return ResponseEntity.notFound().build();
                });
    }

    /**
     * Send a Temporal signal to the workflow that owns this transaction's batch.
     * The workflow's reviewDecision() signal handler will persist the decision
     * and decrement the pending review counter.
     */
    private void sendTemporalSignal(Transaction tx, String decision, String rationale, String reviewerId) {
        String workflowId = "reconciliation-" + tx.getBatch().getId().toString();

        try {
            ReconciliationWorkflow workflow = workflowClient.newWorkflowStub(
                    ReconciliationWorkflow.class, workflowId);
            workflow.reviewDecision(tx.getRowId().toString(), decision, rationale, reviewerId);

            log.info("Temporal signal sent: workflowId={}, txId={}, decision={}",
                    workflowId, tx.getRowId(), decision);
        } catch (Exception e) {
            log.error("Failed to send Temporal signal: workflowId={}, txId={}, error={}",
                    workflowId, tx.getRowId(), e.getMessage());
            throw new RuntimeException("Failed to send review signal to workflow: " + e.getMessage(), e);
        }
    }

    // ── DTOs ─────────────────────────────────────────────────────

    /**
     * Review item response — projected from Transaction entity.
     */
    public record ReviewItemResponse(
            UUID id,
            String transactionRef,
            String amount,
            String currency,
            String transactionDate,
            String counterparty,
            String description,
            String matchStatus,
            String matchConfidence,
            String aiReasoning,
            String aiModel,
            String approvedAt,
            String approvedBy,
            String reviewRationale,
            String batchId,
            String createdAt
    ) {
        public static ReviewItemResponse from(Transaction tx) {
            return new ReviewItemResponse(
                    tx.getRowId(),
                    tx.getTransactionRef(),
                    tx.getAmount() != null ? tx.getAmount().toPlainString() : null,
                    tx.getCurrency(),
                    tx.getTransactionDate() != null ? tx.getTransactionDate().toString() : null,
                    tx.getCounterparty(),
                    tx.getDescription(),
                    tx.getMatchStatus() != null ? tx.getMatchStatus().name() : null,
                    tx.getMatchConfidence() != null ? tx.getMatchConfidence().toPlainString() : null,
                    tx.getAiReasoning(),
                    tx.getAiModel(),
                    tx.getApprovedAt() != null ? tx.getApprovedAt().toString() : null,
                    tx.getApprovedBy(),
                    tx.getReviewRationale(),
                    tx.getBatch() != null ? tx.getBatch().getId().toString() : null,
                    tx.getCreatedAt() != null ? tx.getCreatedAt().toString() : null
            );
        }
    }

    /**
     * Request body for approve/reject actions.
     */
    public record ReviewDecisionRequest(
            String rationale,
            String reviewerId
    ) {}

    /**
     * Request body for bulk approval.
     */
    public record BulkApproveRequest(
            double minConfidencePercent,
            String rationale
    ) {}

    /**
     * Response for bulk approval.
     */
    public record BulkApproveResponse(
            int approvedCount,
            int eligibleCount
    ) {}
}
