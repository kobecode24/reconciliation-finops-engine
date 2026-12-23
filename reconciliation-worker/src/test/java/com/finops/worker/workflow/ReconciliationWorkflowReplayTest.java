package com.finops.worker.workflow;

import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.workflowservice.v1.GetWorkflowExecutionHistoryRequest;
import io.temporal.api.workflowservice.v1.GetWorkflowExecutionHistoryResponse;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.internal.common.WorkflowExecutionHistory;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.testing.WorkflowReplayer;
import io.temporal.worker.Worker;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/**
 * Temporal Workflow Replay Tests — Section 8.2 of the Testing Plan.
 *
 * <p><strong>Purpose:</strong> Catches non-deterministic code changes that would
 * break running workflow executions. Any modification that adds/removes/reorders
 * Activities, Timers, or Signals changes the Event History sequence and MUST be
 * detected before deployment.
 *
 * <p><strong>How it works:</strong>
 * <ol>
 *   <li>A "golden" Event History JSON file is committed to the repo representing
 *       a known-good execution of the workflow.</li>
 *   <li>On every CI build, {@link WorkflowReplayer} replays this history against
 *       the current workflow code.</li>
 *   <li>If the current code would produce a different Event sequence, the replay
 *       throws {@code io.temporal.worker.NonDeterministicException}.</li>
 * </ol>
 *
 * <p><strong>Maintenance:</strong> When you intentionally change the workflow
 * structure (add/remove activities), you must:
 * <ol>
 *   <li>Add {@code Workflow.getVersion()} for backward compatibility</li>
 *   <li>Regenerate the golden history by running
 *       {@link #generateGoldenHistory_HappyPath()}</li>
 * </ol>
 *
 * @see <a href="https://learn.temporal.io/tutorials/java/background-check/durable-execution/">
 *     Temporal Durable Execution Guide</a>
 */
@DisplayName("ReconciliationWorkflow Replay Tests — Non-Determinism Guard")
class ReconciliationWorkflowReplayTest {

    private static final String TASK_QUEUE = "replay-test-queue";
    private static final String HAPPY_PATH_HISTORY_RESOURCE =
            "/workflow-histories/reconciliation_happy_path.json";
    private static final Path GOLDEN_OUTPUT_PATH = Paths.get(
            "src/test/resources/workflow-histories/reconciliation_happy_path.json");

    // ── Test 1: Self-Consistency + Golden Bootstrap ──────────────

    @Test
    @DisplayName("self-consistency: generate history, replay it, and bootstrap golden JSON if missing")
    void selfConsistency_GenerateAndReplay() throws Exception {
        TestWorkflowEnvironment env = TestWorkflowEnvironment.newInstance();
        Worker worker = env.newWorker(TASK_QUEUE);
        worker.registerWorkflowImplementationTypes(ReconciliationWorkflowImpl.class);

        String batchId = UUID.randomUUID().toString();
        String workflowId = "replay-self-consistency-" + batchId;

        ReconciliationActivities activities = mock(ReconciliationActivities.class,
                withSettings().withoutAnnotations());
        when(activities.runMatchingEngine(batchId)).thenReturn(42);
        when(activities.analyzeAnomalies(batchId)).thenReturn(0); // No HITL pause
        worker.registerActivitiesImplementations(activities);

        env.start();

        WorkflowOptions options = WorkflowOptions.newBuilder()
                .setWorkflowId(workflowId)
                .setTaskQueue(TASK_QUEUE)
                .build();
        ReconciliationWorkflow stub = env.getWorkflowClient()
                .newWorkflowStub(ReconciliationWorkflow.class, options);
        stub.process(batchId);

        WorkflowExecutionHistory history = fetchHistory(env, workflowId);
        env.close();

        // Replay must succeed — current code is self-consistent
        assertThatCode(() ->
                WorkflowReplayer.replayWorkflowExecution(history, ReconciliationWorkflowImpl.class)
        ).doesNotThrowAnyException();

        // Auto-bootstrap: write golden JSON if it doesn't exist yet
        if (!Files.exists(GOLDEN_OUTPUT_PATH)) {
            Files.createDirectories(GOLDEN_OUTPUT_PATH.getParent());
            Files.writeString(GOLDEN_OUTPUT_PATH, history.toJson(true), StandardCharsets.UTF_8);
            System.out.println("✓ Golden history auto-generated: " + GOLDEN_OUTPUT_PATH);
        }
    }

    // ── Test 2: Golden History Regression Guard ───────────────────

    @Test
    @DisplayName("regression: replay committed golden history — catches non-deterministic code changes")
    void regression_ReplayFromGoldenHistory() throws Exception {
        InputStream jsonStream = getClass().getResourceAsStream(HAPPY_PATH_HISTORY_RESOURCE);
        Assumptions.assumeTrue(jsonStream != null,
                "Golden history not found at " + HAPPY_PATH_HISTORY_RESOURCE +
                " — run selfConsistency_GenerateAndReplay first to bootstrap");

        String json = new String(jsonStream.readAllBytes(), StandardCharsets.UTF_8);
        WorkflowExecutionHistory history = WorkflowExecutionHistory.fromJson(json);

        assertThatCode(() ->
                WorkflowReplayer.replayWorkflowExecution(history, ReconciliationWorkflowImpl.class)
        ).as("Replay of golden history must succeed — workflow code is backward-compatible")
         .doesNotThrowAnyException();
    }

    // ── Test 3: HITL Signal Path Self-Consistency ─────────────────

    @Test
    @DisplayName("self-consistency: HITL signal path — generate and replay with signals")
    void selfConsistency_HITLSignalPath() throws Exception {
        TestWorkflowEnvironment env = TestWorkflowEnvironment.newInstance();
        Worker worker = env.newWorker(TASK_QUEUE);
        worker.registerWorkflowImplementationTypes(ReconciliationWorkflowImpl.class);

        String batchId = UUID.randomUUID().toString();
        String workflowId = "replay-hitl-" + batchId;

        ReconciliationActivities activities = mock(ReconciliationActivities.class,
                withSettings().withoutAnnotations());
        doNothing().when(activities).downloadAndParseFile(batchId);
        when(activities.runMatchingEngine(batchId)).thenReturn(50);
        when(activities.analyzeAnomalies(batchId)).thenReturn(2); // Triggers HITL
        doNothing().when(activities).processReviewDecision(anyString(), anyString(), anyString(), anyString());
        worker.registerActivitiesImplementations(activities);

        env.start();

        WorkflowOptions options = WorkflowOptions.newBuilder()
                .setWorkflowId(workflowId)
                .setTaskQueue(TASK_QUEUE)
                .build();
        ReconciliationWorkflow stub = env.getWorkflowClient()
                .newWorkflowStub(ReconciliationWorkflow.class, options);
        WorkflowClient.start(stub::process, batchId);

        stub.reviewDecision("tx-1", "APPROVED", "looks good", "checker-1");
        stub.reviewDecision("tx-2", "REJECTED", "amount mismatch", "checker-1");

        env.getWorkflowClient()
                .newUntypedWorkflowStub(workflowId)
                .getResult(Void.class);

        WorkflowExecutionHistory history = fetchHistory(env, workflowId);
        env.close();

        assertThatCode(() ->
                WorkflowReplayer.replayWorkflowExecution(history, ReconciliationWorkflowImpl.class)
        ).doesNotThrowAnyException();
    }

    // ── Helper ────────────────────────────────────────────────────

    private static WorkflowExecutionHistory fetchHistory(
            TestWorkflowEnvironment env, String workflowId) {
        GetWorkflowExecutionHistoryResponse response = env.getWorkflowServiceStubs()
                .blockingStub()
                .getWorkflowExecutionHistory(
                        GetWorkflowExecutionHistoryRequest.newBuilder()
                                .setNamespace("default")
                                .setExecution(WorkflowExecution.newBuilder()
                                        .setWorkflowId(workflowId)
                                        .build())
                                .build());
        return new WorkflowExecutionHistory(response.getHistory());
    }
}
