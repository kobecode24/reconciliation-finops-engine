package com.finops.worker.workflow;

import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;

/**
 * Temporal activity interface — each method is a retryable activity step.
 */
@ActivityInterface
public interface ReconciliationActivities {

    @ActivityMethod
    void downloadAndParseFile(String batchId);

    @ActivityMethod
    int runMatchingEngine(String batchId);

    /** Analyze top-N unmatched transactions via AI (separate from deterministic matching) */
    @ActivityMethod
    int analyzeAnomalies(String batchId);

    @ActivityMethod
    void updateBatchStatus(String batchId, String status, int matched, int unmatched, int discrepancies);

    /**
     * Process a HITL review decision — persist the approve/reject to the database.
     * Called by the workflow's reviewDecision signal handler.
     *
     * @param transactionId UUID of the transaction being reviewed
     * @param decision      "APPROVED" or "REJECTED"
     * @param rationale     human-written justification
     */
    @ActivityMethod
    void processReviewDecision(String transactionId, String decision, String rationale);

    @ActivityMethod
    void publishCompletionEvent(String batchId);
}
