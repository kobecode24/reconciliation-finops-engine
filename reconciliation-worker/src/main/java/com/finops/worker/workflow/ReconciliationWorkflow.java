package com.finops.worker.workflow;

import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * Temporal workflow interface for reconciliation batch processing.
 * Orchestrates: file download → parse → match → AI analysis → HITL review → publish events.
 *
 * <p><strong>HITL Signal Flow (SOX 404):</strong>
 * <ol>
 *   <li>AI analyzes unmatched transactions → sets status to AI_SUGGESTED</li>
 *   <li>Workflow pauses via {@code Workflow.await()} if AI suggestions exist</li>
 *   <li>TransactionReviewController sends {@link #reviewDecision} signals</li>
 *   <li>Workflow resumes when all reviews are complete</li>
 * </ol>
 */
@WorkflowInterface
public interface ReconciliationWorkflow {

    @WorkflowMethod
    void process(String batchId);

    /**
     * Signal from TransactionReviewController when a reviewer approves/rejects
     * an AI-suggested match. Each signal decrements the pending review counter.
     *
     * <p><strong>Idempotency:</strong> Duplicate signals for the same transactionId
     * are ignored via a {@code Set<String> processedReviewIds} guard in the implementation.
     *
     * @param transactionId UUID of the transaction being reviewed
     * @param decision      "APPROVED" or "REJECTED"
     * @param rationale     human-written justification for the decision
     * @param reviewerId    Keycloak subject of the reviewer (null in signals sent before this
     *                      parameter existed)
     */
    @SignalMethod
    void reviewDecision(String transactionId, String decision, String rationale, String reviewerId);

    /**
     * Query: how many AI suggestions are still pending human review?
     * Used by the dashboard to show real-time review queue depth.
     */
    @QueryMethod
    int getPendingReviewCount();
}
