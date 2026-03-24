package com.finops.worker.consumer;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.enums.BatchStatus;
import com.finops.worker.domain.repository.BatchRepository;
import com.finops.worker.workflow.ReconciliationWorkflow;
import io.temporal.api.enums.v1.WorkflowIdConflictPolicy;
import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Kafka consumer — listens for ClaimCheckEvents from the API Gateway.
 * Creates a batch record in the database and triggers the Temporal workflow.
 *
 * <p>Design principles (Reports 3, 4, 5, 6):
 * <ul>
 *   <li><strong>Thin consumer</strong>: Only extracts IDs, persists the batch record
 *       (the workflow needs it), and fires the async Temporal trigger. No business logic.</li>
 *   <li><strong>Async invocation</strong>: {@code WorkflowClient.start()} is fire-and-forget.
 *       The Kafka consumer thread is unblocked in milliseconds, preventing partition lag
 *       and max.poll.interval.ms violations.</li>
 *   <li><strong>Deterministic WorkflowId</strong>: Derived from {@code batchId} to enable
 *       deduplication when Kafka delivers the same message multiple times (at-least-once).</li>
 *   <li><strong>IdConflictPolicy=USE_EXISTING</strong>: Silently absorbs duplicate events
 *       while the workflow is still running — no exception thrown.</li>
 *   <li><strong>IdReusePolicy=ALLOW_DUPLICATE_FAILED_ONLY</strong>: Prevents replay of
 *       successfully completed workflows, but allows retry of failed ones.</li>
 *   <li><strong>autoStartup feature flag</strong>: Toggled via
 *       {@code reconciliation.worker.enabled} for blue-green deployments and debugging.</li>
 *   <li><strong>Defensive extraction</strong>: Uses {@code Objects.toString(obj, null)}
 *       instead of direct {@code (String)} casts to prevent {@code ClassCastException},
 *       which Spring Kafka classifies as non-retryable (bypasses all retry backoff).</li>
 *   <li><strong>Exception propagation</strong>: Re-throws exceptions to let
 *       {@code DefaultErrorHandler} manage retry + DLT routing. Never swallow.</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BatchIngestionConsumer {

    private final BatchRepository batchRepository;
    private final WorkflowClient workflowClient;
    @Qualifier("taskQueue")
    private final String taskQueue;

    @KafkaListener(
            topics = "finops.batch.ingestion",
            groupId = "reconciliation-group",
            containerFactory = "kafkaListenerContainerFactory",
            autoStartup = "${reconciliation.worker.enabled:true}"
    )
    public void consumeBatchEvent(Map<String, Object> event) {
        // Declare outside try so it's available in catch for logging
        String batchIdStr = null;

        try {
            // ── Defensive field extraction ─────────────────────────
            // Uses Objects.toString(obj, null) instead of (String) cast to prevent
            // ClassCastException if Jackson deserializes a UUID as a non-String type.
            // ClassCastException is classified as non-retryable by DefaultErrorHandler,
            // which would bypass all retry backoff and send directly to DLT.
            batchIdStr = Objects.toString(event.get("batchId"), null);
            String fileName = Objects.toString(event.get("fileName"), null);
            String fileType = Objects.toString(event.get("fileType"), null);
            String objectKey = Objects.toString(event.get("objectKey"), null);
            String uploadedBy = Objects.toString(event.get("uploadedBy"), null);
            Number fileSizeBytes = (Number) event.get("fileSizeBytes");

            log.info("Received batch ingestion event: batchId={}, file={}, key={}",
                    batchIdStr, fileName, objectKey);

            UUID batchId = UUID.fromString(batchIdStr);

            // ── Persist batch record ──────────────────────────────
            // The workflow's first activity (downloadAndParseFile) expects this
            // record to exist — it reads the batch to get fileName, filePath, etc.
            ReconciliationBatch batch = ReconciliationBatch.builder()
                    .id(batchId)
                    .fileName(fileName)
                    .filePath(objectKey)
                    .fileType(fileType != null ? fileType : "CSV")
                    .fileSizeBytes(fileSizeBytes != null ? fileSizeBytes.longValue() : null)
                    .uploadedBy(uploadedBy)
                    .status(BatchStatus.PENDING)
                    .build();

            batchRepository.save(batch);
            log.info("Batch record created: batchId={}, status=PENDING", batchId);

            // ── Trigger Temporal ReconciliationWorkflow ────────────
            // Deterministic WorkflowId from batchId → idempotent under Kafka's
            // at-least-once delivery. USE_EXISTING silently absorbs duplicates
            // while the workflow is running. ALLOW_DUPLICATE_FAILED_ONLY prevents
            // replaying successful workflows but allows retry of failed ones.
            WorkflowOptions options = WorkflowOptions.newBuilder()
                    .setTaskQueue(taskQueue)
                    .setWorkflowId("reconciliation-" + batchId)
                    .setWorkflowIdConflictPolicy(
                            WorkflowIdConflictPolicy.WORKFLOW_ID_CONFLICT_POLICY_USE_EXISTING)
                    .setWorkflowIdReusePolicy(
                            WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_ALLOW_DUPLICATE_FAILED_ONLY)
                    .build();

            ReconciliationWorkflow workflow = workflowClient.newWorkflowStub(
                    ReconciliationWorkflow.class, options);

            // Async fire-and-forget: unblocks Kafka consumer thread in milliseconds.
            // The workflow executes independently on the Temporal worker.
            WorkflowClient.start(workflow::process, batchId.toString());

            log.info("Temporal workflow triggered: workflowId=reconciliation-{}", batchId);

        } catch (Exception e) {
            log.error("Failed to process batch ingestion event: batchId={}", batchIdStr, e);
            // Re-throw to let DefaultErrorHandler manage retry (3x with 1s backoff)
            // and route to finops.batch.ingestion-dlt via DeadLetterPublishingRecoverer.
            // NEVER swallow — swallowing causes Kafka to commit the offset as if
            // processing succeeded, silently losing the message.
            throw e;
        }
    }
}
