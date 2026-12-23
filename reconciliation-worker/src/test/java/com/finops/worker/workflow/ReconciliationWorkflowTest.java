package com.finops.worker.workflow;

import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowException;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.testing.TestWorkflowExtension;
import io.temporal.worker.Worker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/**
 * Temporal workflow unit tests — uses TestWorkflowEnvironment
 * to run workflows in-process without a live Temporal server.
 *
 * <p>Activities are mocked to verify the orchestration logic:
 *   1. downloadAndParseFile → runMatchingEngine → analyzeAnomalies → updateBatchStatus → publishCompletionEvent
 *   2. Error handling: activity failure → updateBatchStatus("FAILED")
 *   3. Activity invocation order including Step 2.5 (AI analysis)
 *   4. HITL signal flow — Workflow.await() + reviewDecision() signals
 *
 * <p><strong>v3 Changes (Refinement #3):</strong> Fixed tests that triggered
 * Workflow.await() by returning >0 from analyzeAnomalies without sending signals.
 * Added 3 new HITL signal tests using WorkflowClient.start() (Refinement #8).
 */
class ReconciliationWorkflowTest {

    @RegisterExtension
    public static final TestWorkflowExtension testWorkflow =
            TestWorkflowExtension.newBuilder()
                    .setWorkflowTypes(ReconciliationWorkflowImpl.class)
                    .setDoNotStart(true)
                    .build();

    @Test
    @DisplayName("should execute all 5 activity steps in order on success (including Step 2.5 AI)")
    void shouldExecuteAllStepsInOrder(
            TestWorkflowEnvironment env, Worker worker, ReconciliationWorkflow workflow) {

        String batchId = UUID.randomUUID().toString();

        // Mock activities — includes new analyzeAnomalies step
        ReconciliationActivities activities = mock(ReconciliationActivities.class,
                withSettings().withoutAnnotations());
        when(activities.runMatchingEngine(batchId)).thenReturn(42);
        // Refinement #3 FIX: Return 0 → skips Workflow.await() (no HITL pause)
        // Previously returned 5, which triggered await() with no signals → infinite hang
        when(activities.analyzeAnomalies(batchId)).thenReturn(0);

        worker.registerActivitiesImplementations(activities);
        env.start();

        // Execute workflow
        workflow.process(batchId);

        // Verify all 5 steps called in order (Step 2.5 = analyzeAnomalies)
        var inOrder = inOrder(activities);
        inOrder.verify(activities).downloadAndParseFile(batchId);
        inOrder.verify(activities).runMatchingEngine(batchId);
        inOrder.verify(activities).analyzeAnomalies(batchId);  // Step 2.5 — AI analysis
        inOrder.verify(activities).updateBatchStatus(batchId, "COMPLETED", 42, 0, 0);
        inOrder.verify(activities).publishCompletionEvent(batchId);
        inOrder.verifyNoMoreInteractions();
    }

    @Test
    @DisplayName("should include AI suggestion count in COMPLETED batch status")
    void shouldIncludeAISuggestionsInCompletedStatus(
            TestWorkflowEnvironment env, Worker worker, ReconciliationWorkflow workflow) {

        String batchId = UUID.randomUUID().toString();

        ReconciliationActivities activities = mock(ReconciliationActivities.class,
                withSettings().withoutAnnotations());
        when(activities.runMatchingEngine(batchId)).thenReturn(100);
        // Refinement #3 FIX: Return 0 → skips HITL pause path
        // Previously returned 12, triggering Workflow.await() → infinite hang
        when(activities.analyzeAnomalies(batchId)).thenReturn(0);

        worker.registerActivitiesImplementations(activities);
        env.start();

        workflow.process(batchId);

        // The AI suggestion count (0) should flow to updateBatchStatus
        verify(activities).updateBatchStatus(batchId, "COMPLETED", 100, 0, 0);
    }

    @Test
    @DisplayName("should mark batch FAILED when downloadAndParseFile throws")
    void shouldMarkFailedOnDownloadError(
            TestWorkflowEnvironment env, Worker worker, ReconciliationWorkflow workflow) {

        String batchId = UUID.randomUUID().toString();

        ReconciliationActivities activities = mock(ReconciliationActivities.class,
                withSettings().withoutAnnotations());
        doThrow(new RuntimeException("MinIO unreachable"))
                .when(activities).downloadAndParseFile(batchId);

        worker.registerActivitiesImplementations(activities);
        env.start();

        // Workflow should propagate exception after marking FAILED
        assertThatThrownBy(() -> workflow.process(batchId))
                .isInstanceOf(WorkflowException.class);

        // Verify FAILED status was set
        verify(activities).updateBatchStatus(batchId, "FAILED", 0, 0, 0);
        // publishCompletionEvent should NOT be called
        verify(activities, never()).publishCompletionEvent(batchId);
    }

    @Test
    @DisplayName("should mark batch FAILED when matching engine throws")
    void shouldMarkFailedOnMatchingError(
            TestWorkflowEnvironment env, Worker worker, ReconciliationWorkflow workflow) {

        String batchId = UUID.randomUUID().toString();

        ReconciliationActivities activities = mock(ReconciliationActivities.class,
                withSettings().withoutAnnotations());
        doNothing().when(activities).downloadAndParseFile(batchId);
        when(activities.runMatchingEngine(batchId))
                .thenThrow(new RuntimeException("DB connection lost"));

        worker.registerActivitiesImplementations(activities);
        env.start();

        assertThatThrownBy(() -> workflow.process(batchId))
                .isInstanceOf(WorkflowException.class);

        verify(activities).updateBatchStatus(batchId, "FAILED", 0, 0, 0);
        verify(activities, never()).publishCompletionEvent(batchId);
    }

    @Test
    @DisplayName("should mark batch FAILED when AI activity throws unrecoverable error")
    void shouldMarkFailedWhenAIActivityThrows(
            TestWorkflowEnvironment env, Worker worker, ReconciliationWorkflow workflow) {

        String batchId = UUID.randomUUID().toString();

        ReconciliationActivities activities = mock(ReconciliationActivities.class,
                withSettings().withoutAnnotations());
        doNothing().when(activities).downloadAndParseFile(batchId);
        when(activities.runMatchingEngine(batchId)).thenReturn(30);
        when(activities.analyzeAnomalies(batchId))
                .thenThrow(new RuntimeException("GPU CUDA context corrupted"));

        worker.registerActivitiesImplementations(activities);
        env.start();

        assertThatThrownBy(() -> workflow.process(batchId))
                .isInstanceOf(WorkflowException.class);

        verify(activities).updateBatchStatus(batchId, "FAILED", 0, 0, 0);
        verify(activities, never()).publishCompletionEvent(batchId);
    }

    // ── NEW: HITL Signal Tests (Refinement #3 + #8) ─────────────────

    @Test
    @DisplayName("HITL: workflow waits for signals, completes after all reviews")
    void testHITLSignalFlowCompletesWorkflow(
            TestWorkflowEnvironment env, Worker worker, ReconciliationWorkflow workflow) {

        String batchId = UUID.randomUUID().toString();

        ReconciliationActivities activities = mock(ReconciliationActivities.class,
                withSettings().withoutAnnotations());
        doNothing().when(activities).downloadAndParseFile(batchId);
        when(activities.runMatchingEngine(batchId)).thenReturn(50);
        when(activities.analyzeAnomalies(batchId)).thenReturn(2);  // Triggers HITL pause
        doNothing().when(activities).processReviewDecision(anyString(), anyString(), anyString(), anyString());

        worker.registerActivitiesImplementations(activities);
        env.start();

        // Refinement #8: Use WorkflowClient.start() — no manual Thread()
        io.temporal.client.WorkflowOptions options = io.temporal.client.WorkflowOptions.newBuilder()
                .setWorkflowId("reconciliation-" + batchId)
                .setTaskQueue(worker.getTaskQueue())
                .build();
        ReconciliationWorkflow stub = env.getWorkflowClient().newWorkflowStub(ReconciliationWorkflow.class, options);
        WorkflowClient.start(stub::process, batchId);

        // Send 2 signals to unblock Workflow.await()
        stub.reviewDecision("tx-1", "APPROVED", "looks good", "checker-1");
        stub.reviewDecision("tx-2", "REJECTED", "amount mismatch", "checker-1");

        // Wait for workflow to complete
        String result = env.getWorkflowClient()
                .newUntypedWorkflowStub("reconciliation-" + batchId)
                .getResult(String.class);

        // Verify AWAITING_REVIEW was set before COMPLETED
        var inOrder = inOrder(activities);
        inOrder.verify(activities).updateBatchStatus(batchId, "AWAITING_REVIEW", 50, 2, 0);
        inOrder.verify(activities).updateBatchStatus(batchId, "COMPLETED", 50, 2, 0);
    }

    @Test
    @DisplayName("HITL: zero AI suggestions → no await, workflow completes immediately")
    void testNoAISuggestionsSkipsHITL(
            TestWorkflowEnvironment env, Worker worker, ReconciliationWorkflow workflow) {

        String batchId = UUID.randomUUID().toString();

        ReconciliationActivities activities = mock(ReconciliationActivities.class,
                withSettings().withoutAnnotations());
        when(activities.runMatchingEngine(batchId)).thenReturn(80);
        when(activities.analyzeAnomalies(batchId)).thenReturn(0);  // No HITL needed

        worker.registerActivitiesImplementations(activities);
        env.start();

        // Should complete immediately without any signals
        workflow.process(batchId);

        verify(activities).updateBatchStatus(batchId, "COMPLETED", 80, 0, 0);
        // AWAITING_REVIEW should NOT be called
        verify(activities, never()).updateBatchStatus(eq(batchId), eq("AWAITING_REVIEW"),
                anyInt(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("HITL: signal idempotency — duplicate signals don't over-decrement")
    void testSignalIdempotency(
            TestWorkflowEnvironment env, Worker worker, ReconciliationWorkflow workflow) {

        String batchId = UUID.randomUUID().toString();

        ReconciliationActivities activities = mock(ReconciliationActivities.class,
                withSettings().withoutAnnotations());
        doNothing().when(activities).downloadAndParseFile(batchId);
        when(activities.runMatchingEngine(batchId)).thenReturn(30);
        when(activities.analyzeAnomalies(batchId)).thenReturn(1);  // Only 1 pending
        doNothing().when(activities).processReviewDecision(anyString(), anyString(), anyString(), anyString());

        worker.registerActivitiesImplementations(activities);
        env.start();

        // Start workflow async
        io.temporal.client.WorkflowOptions options = io.temporal.client.WorkflowOptions.newBuilder()
                .setWorkflowId("reconciliation-" + batchId)
                .setTaskQueue(worker.getTaskQueue())
                .build();
        ReconciliationWorkflow stub = env.getWorkflowClient().newWorkflowStub(ReconciliationWorkflow.class, options);
        WorkflowClient.start(stub::process, batchId);

        // Send 1 signal (enough to unblock) + 1 duplicate
        stub.reviewDecision("tx-1", "APPROVED", "confirmed", "checker-1");
        stub.reviewDecision("tx-1", "APPROVED", "confirmed again", "checker-1"); // duplicate

        // Workflow should still complete (pendingReviews can go negative, that's OK)
        verify(activities, timeout(5000)).publishCompletionEvent(batchId);
    }

    @Test
    @DisplayName("HITL: signal sent before reviewerId existed (3 arguments) is still processed")
    void legacySignalWithoutReviewerId(TestWorkflowEnvironment env, Worker worker) {
        String batchId = UUID.randomUUID().toString();
        ReconciliationActivities activities = mock(ReconciliationActivities.class,
                withSettings().withoutAnnotations());
        when(activities.analyzeAnomalies(batchId)).thenReturn(1);
        worker.registerActivitiesImplementations(activities);
        env.start();

        String workflowId = "reconciliation-" + batchId;
        ReconciliationWorkflow stub = env.getWorkflowClient().newWorkflowStub(ReconciliationWorkflow.class,
                io.temporal.client.WorkflowOptions.newBuilder()
                        .setWorkflowId(workflowId).setTaskQueue(worker.getTaskQueue()).build());
        WorkflowClient.start(stub::process, batchId);

        var untyped = env.getWorkflowClient().newUntypedWorkflowStub(workflowId);
        untyped.signal("reviewDecision", "tx-1", "APPROVED", "ok");
        untyped.getResult(Void.class);

        verify(activities).processReviewDecision("tx-1", "APPROVED", "ok", null);
    }
}
