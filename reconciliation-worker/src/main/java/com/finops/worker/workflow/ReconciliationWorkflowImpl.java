package com.finops.worker.workflow;

import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Workflow;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

/**
 * Temporal workflow implementation — orchestrates the reconciliation pipeline:
 *   1. Download file from MinIO + parse CSV/XLSX → persist transactions
 *   2. Run matching engine → find matched/discrepancy pairs
 *   3. AI anomaly analysis → suggest matches for unmatched transactions
 *   4. HITL pause → Workflow.await() until all AI suggestions are reviewed
 *   5. Update batch status with match results
 *   6. Publish completion event to outbox → Kafka
 *
 * <p><strong>HITL Signal Flow (SOX 404 Compliance):</strong>
 * If AI produces suggestions, the workflow pauses via {@code Workflow.await()}.
 * The {@link #reviewDecision} signal method is called by the
 * {@code TransactionReviewController} when a human approves/rejects.
 * Each signal decrements the pending review counter. When all reviews are
 * complete, the workflow resumes and publishes the completion event.
 *
 * <p><strong>Signal Idempotency:</strong> A {@code Set<String> processedReviewIds}
 * prevents duplicate signals from double-click or UI retry from decrementing
 * the counter twice. Verified from Temporal official docs:
 * "Usually, you'll want your message handlers to be idempotent."
 *
 * <p><strong>Reports 11-12 Fix — ContinueAsNew REMOVED:</strong>
 * <ul>
 *   <li>Activity heartbeats do NOT append to Event History — they update mutable state.</li>
 *   <li>This pipeline generates ~29+ events total, never approaching the 50,000 event limit.</li>
 *   <li>ContinueAsNew resets execution from line 1 — passing only batchId without
 *       completed-step state creates an infinite re-processing loop.</li>
 * </ul>
 *
 * <p>Heartbeat timeout: If a worker dies mid-activity, Temporal detects the
 * missing heartbeat within 30s and reschedules on a surviving worker.
 */
@Slf4j
public class ReconciliationWorkflowImpl implements ReconciliationWorkflow {

    private final ReconciliationActivities activities =
            Workflow.newActivityStub(ReconciliationActivities.class,
                    ActivityOptions.newBuilder()
                            .setStartToCloseTimeout(Duration.ofHours(2))   // Change 21: was 10min, too short for 1M+ rows
                            .setScheduleToCloseTimeout(Duration.ofHours(24)) // Change 21: business SLA enforcement
                            .setHeartbeatTimeout(Duration.ofSeconds(30)) // Detect dead workers in 30s
                            .setRetryOptions(io.temporal.common.RetryOptions.newBuilder()
                                    .setMaximumAttempts(3)
                                    .setInitialInterval(Duration.ofSeconds(5))
                                    .setBackoffCoefficient(2.0)
                                    .build())
                            .build());

    // ── AI Activity Stub — separate from deterministic activities (Correction #1) ──
    // Independent timeout: AI can take minutes per batch, deterministic takes seconds.
    // 60s heartbeat allows per-transaction progress tracking and cancellation detection.
    private final ReconciliationActivities aiActivities =
            Workflow.newActivityStub(ReconciliationActivities.class,
                    ActivityOptions.newBuilder()
                            .setStartToCloseTimeout(Duration.ofHours(1))     // AI may process 100 transactions
                            .setScheduleToCloseTimeout(Duration.ofHours(4))  // Business SLA for AI analysis
                            .setHeartbeatTimeout(Duration.ofSeconds(60))     // Per-transaction heartbeat
                            .setRetryOptions(io.temporal.common.RetryOptions.newBuilder()
                                    .setMaximumAttempts(2)                    // Fewer retries than deterministic
                                    .setInitialInterval(Duration.ofSeconds(10))
                                    .setBackoffCoefficient(2.0)
                                    .build())
                            .build());

    // ── HITL Signal State (SOX 404) ─────────────────────────────────────
    // These fields are durable — Temporal persists them across workflow replays.
    private int pendingReviews = 0;
    private final Set<String> processedReviewIds = new HashSet<>();

    @Override
    public void process(String batchId) {
        log.info("Reconciliation workflow started: batchId={}", batchId);

        try {
            // Step 1: Download and parse the file (heartbeats every 500 rows)
            activities.downloadAndParseFile(batchId);

            // Step 2: Deterministic matching — fast, CPU-only (unchanged)
            int matchCount = activities.runMatchingEngine(batchId);

            // Step 2.5: AI Anomaly Analysis — separate activity (Correction #1)
            // Runs AFTER deterministic matching, only on remaining UNMATCHED.
            // Uses independent timeout and retry config (aiActivities stub).
            int aiSuggestions = aiActivities.analyzeAnomalies(batchId);

            // ── Step 2.6: HITL Pause (SOX 404 Compliance) ──────────────────
            // If AI produced suggestions, workflow pauses and waits for human review.
            // The TransactionReviewController sends reviewDecision() signals.
            if (aiSuggestions > 0) {
                this.pendingReviews += aiSuggestions;
                activities.updateBatchStatus(batchId, "AWAITING_REVIEW", matchCount, aiSuggestions, 0);

                log.info("HITL pause: batchId={}, pendingReviews={} — waiting for human approval",
                        batchId, pendingReviews);

                // Workflow.await() blocks until the condition is true.
                // Each reviewDecision() signal decrements pendingReviews.
                // The workflow is durable — it can wait for days/weeks without resource cost.
                Workflow.await(() -> this.pendingReviews <= 0);

                log.info("HITL complete: batchId={} — all reviews processed, resuming workflow", batchId);
            }

            // Step 3: Update batch with final results
            activities.updateBatchStatus(batchId, "COMPLETED", matchCount, aiSuggestions, 0);

            // Step 4: Publish completion event
            activities.publishCompletionEvent(batchId);

            log.info("Reconciliation workflow completed: batchId={}, matches={}, aiSuggestions={}",
                    batchId, matchCount, aiSuggestions);

        } catch (Exception e) {
            log.error("Reconciliation workflow failed: batchId={}", batchId, e);
            activities.updateBatchStatus(batchId, "FAILED", 0, 0, 0);
            throw e;
        }
    }

    /**
     * Signal handler: Receives review decisions from TransactionReviewController.
     *
     * <p><strong>Idempotency guard:</strong> Uses {@code processedReviewIds} Set to
     * prevent double-decrement from duplicate signals (double-click, UI retry, network retry).
     * Verified from Temporal Community Forum thread "Deduping workflow signals".
     */
    @Override
    public void reviewDecision(String transactionId, String decision, String rationale, String reviewerId) {
        // Idempotency guard — ignore duplicate signals for the same transaction
        if (!processedReviewIds.add(transactionId)) {
            log.warn("Duplicate reviewDecision signal ignored: txId={}", transactionId);
            return;
        }

        log.info("Review decision received: txId={}, decision={}", transactionId, decision);

        // Persist the decision via a Temporal activity (retryable)
        activities.processReviewDecision(transactionId, decision, rationale, reviewerId);

        // Decrement the counter — when it reaches 0, Workflow.await() unblocks
        pendingReviews--;

        log.info("Pending reviews remaining: {}", pendingReviews);
    }

    /**
     * Query method: Returns the number of AI suggestions still pending human review.
     * Called by the dashboard to show real-time review queue depth.
     */
    @Override
    public int getPendingReviewCount() {
        return pendingReviews;
    }
}
