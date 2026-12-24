package com.finops.worker.config;

import com.finops.worker.workflow.ImportActivitiesImpl;
import com.finops.worker.workflow.ImportWorkflow;
import com.finops.worker.workflow.ImportWorkflowImpl;
import com.finops.worker.workflow.ReleaseCheckWorkflow;
import com.finops.worker.workflow.ReleaseCheckWorkflowImpl;
import com.finops.worker.workflow.RunActivities;
import com.finops.worker.workflow.RunActivitiesImpl;
import com.finops.worker.workflow.RunProgress;
import com.finops.worker.workflow.RunWorkflow;
import com.finops.worker.workflow.RunWorkflowImpl;
import com.finops.worker.workflow.WorkItem;
import io.opentelemetry.api.OpenTelemetry;
import io.temporal.activity.ActivityOptions;
import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.deployment.v1.WorkerDeploymentVersion;
import io.temporal.api.deployment.v1.WorkerDeploymentVersionInfo;
import io.temporal.api.enums.v1.EventType;
import io.temporal.api.enums.v1.RoutingConfigUpdateState;
import io.temporal.api.enums.v1.VersionDrainageStatus;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.api.enums.v1.WorkflowTaskFailedCause;
import io.temporal.api.history.v1.HistoryEvent;
import io.temporal.api.workflow.v1.WorkflowExecutionInfo;
import io.temporal.api.workflowservice.v1.DescribeWorkerDeploymentRequest;
import io.temporal.api.workflowservice.v1.DescribeWorkerDeploymentVersionRequest;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionRequest;
import io.temporal.api.workflowservice.v1.SetWorkerDeploymentCurrentVersionRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowStub;
import io.temporal.common.VersioningBehavior;
import io.temporal.common.VersioningOverride;
import io.temporal.common.interceptors.WorkerInterceptorBase;
import io.temporal.common.interceptors.WorkflowInboundCallsInterceptor;
import io.temporal.common.interceptors.WorkflowInboundCallsInterceptorBase;
import io.temporal.common.interceptors.WorkflowOutboundCallsInterceptor;
import io.temporal.common.interceptors.WorkflowOutboundCallsInterceptorBase;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerFactory;
import io.temporal.worker.WorkerFactoryOptions;
import io.temporal.worker.WorkerOptions;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowVersioningBehavior;
import org.awaitility.core.ThrowingRunnable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/** New versions of the worker while workflows are open. The test server in memory knows no versions, so this is a real one. */
class WorkerVersionsTest {

    private static final GenericContainer<?> SERVER = new GenericContainer<>("temporalio/temporal:1.11.0")
            .withCommand("server", "start-dev", "--headless", "--ip", "0.0.0.0",
                    // Asks more often than every three minutes whether an old version still has work
                    "--dynamic-config-value", "matching.wv.VersionDrainageStatusVisibilityGracePeriod=\"1s\"",
                    "--dynamic-config-value", "matching.wv.VersionDrainageStatusRefreshInterval=\"1s\"")
            .withExposedPorts(7233)
            .waitingFor(Wait.forLogMessage(".*Server:.*", 1));

    private static WorkflowServiceStubs stubs;
    private static WorkflowClient client;

    /** Every test has its own queue and its own deployment. */
    private final String name = "test-" + UUID.randomUUID();
    private final WorkItem item = new WorkItem("acme", UUID.randomUUID());
    private final List<WorkerFactory> workers = new ArrayList<>();

    /** The database: what is still to decide, and when the next open item is due. */
    private volatile int pending = 1;
    private volatile LocalDate due;
    private volatile boolean reviewed;

    @BeforeAll
    static void connect() {
        SERVER.start();
        stubs = WorkflowServiceStubs.newServiceStubs(WorkflowServiceStubsOptions.newBuilder()
                .setTarget(SERVER.getHost() + ":" + SERVER.getMappedPort(7233)).build());
        client = WorkflowClient.newInstance(stubs);
    }

    @AfterAll
    static void disconnect() {
        stubs.shutdownNow();
        SERVER.stop();
    }

    @AfterEach
    void stopWorkers() {
        workers.forEach(WorkerFactory::shutdownNow);
    }

    /** What a developer may do without a thought: one more step at the beginning. */
    public static class ChangedRunWorkflow extends RunWorkflowImpl {
        private final RunActivities activities = Workflow.newActivityStub(RunActivities.class,
                ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofMinutes(1)).build());

        @Override
        @WorkflowVersioningBehavior(VersioningBehavior.PINNED)
        public void reconcile(WorkItem run, RunProgress progress) {
            activities.countPendingProposals(run);
            super.reconcile(run, progress);
        }
    }

    @Test
    @DisplayName("an open review survives a new version with other steps, and new runs use the new version")
    void openReview() {
        RunActivitiesImpl v1 = release("1");
        RunWorkflow open = startRun("open");
        waitForReview(v1);

        RunActivitiesImpl v2 = activities();
        start("2", ChangedRunWorkflow.class, v2);
        makeCurrent("2");
        pending = 0;
        open.proposalDecided();

        finish(open);
        verify(v1).match(item);
        verify(v2, never()).match(any());
        verify(v1, never()).complete(any());
        verify(v2).complete(item);
        assertThat(failedTasks("open")).isEmpty();
        assertThat(versionOf("open")).isEqualTo("2");

        finish(startRun("new"));
        verify(v2).match(item);
        verify(v1, times(1)).match(any());
    }

    @Test
    @DisplayName("counter-check: without versions the same change breaks the open review")
    void withoutVersions() {
        RunActivitiesImpl old = activities();
        WorkerFactory before = start("", RunWorkflowImpl.class, old);
        RunWorkflow open = startRun("open");
        waitForReview(old);
        before.shutdownNow();
        before.awaitTermination(10, TimeUnit.SECONDS);

        RunActivitiesImpl changed = activities();
        start("", ChangedRunWorkflow.class, changed);
        pending = 0;
        open.proposalDecided();

        eventually(() -> assertThat(failedTasks("open"))
                .contains(WorkflowTaskFailedCause.WORKFLOW_TASK_FAILED_CAUSE_NON_DETERMINISTIC_ERROR));
        assertThat(isOpen("open")).isTrue();
        verify(changed, never()).complete(any());
    }

    @Test
    @DisplayName("a decision in the very moment of the move is not lost, and the old version can go")
    void decisionDuringTheMove() {
        RunActivitiesImpl v1 = activities();
        AtomicBoolean moving = new AtomicBoolean();
        start("1", RunWorkflowImpl.class, v1, new BeforeMove(() -> {
            if (moving.compareAndSet(false, true)) {
                pending = 0;
                client.newWorkflowStub(RunWorkflow.class, id("open")).proposalDecided();
            }
        }));
        makeCurrent("1");
        pending = 2;
        RunWorkflow open = startRun("open");
        waitForReview(v1);
        String firstRun = WorkflowStub.fromTyped(open).getExecution().getRunId();

        RunActivitiesImpl v2 = release("2");
        pending = 1;
        open.proposalDecided();

        finish(open); // without the second signal it would take six hours
        verify(v2).complete(item);
        assertThat(moving).isTrue();
        // Temporal refused the first try to move, because the workflow had not seen the signal yet
        assertThat(failedTasks("open", firstRun))
                .containsExactly(WorkflowTaskFailedCause.WORKFLOW_TASK_FAILED_CAUSE_UNHANDLED_COMMAND);
        assertThat(events("open", firstRun, EventType.EVENT_TYPE_WORKFLOW_EXECUTION_SIGNALED)).hasSize(2);
        eventually(() -> assertThat(drainage("1")).isEqualTo(VersionDrainageStatus.VERSION_DRAINAGE_STATUS_DRAINED));
    }

    @Test
    @DisplayName("a run that only reminds moves too, and nobody is reminded twice")
    void reminders() {
        pending = 0;
        due = LocalDate.now(ZoneOffset.UTC).plusDays(7);
        RunActivitiesImpl v1 = release("1");
        RunWorkflow open = startRun("open");
        eventually(() -> verify(v1).remind(any(), any()));
        eventually(() -> assertThat(events("open", "", EventType.EVENT_TYPE_TIMER_STARTED)).hasSize(1));

        RunActivitiesImpl v2 = release("2");
        assertThat(drainage("1")).isEqualTo(VersionDrainageStatus.VERSION_DRAINAGE_STATUS_DRAINING);
        open.proposalDecided();

        eventually(() -> assertThat(versionOf("open")).isEqualTo("2"));
        eventually(() -> assertThat(drainage("1")).isEqualTo(VersionDrainageStatus.VERSION_DRAINAGE_STATUS_DRAINED));
        assertThat(isOpen("open")).isTrue();
        verify(v1, times(1)).remind(any(), any());
        verifyNoInteractions(v2);
    }

    @Test
    @DisplayName("workflows from before the first version finish on it")
    void startedWithoutVersion() {
        RunActivitiesImpl old = activities();
        start("", RunWorkflowImpl.class, old);
        RunWorkflow open = startRun("open");
        ImportWorkflow statement = startImport("statement");
        waitForReview(old);
        eventually(() -> assertThat(events("statement", "", EventType.EVENT_TYPE_TIMER_STARTED)).hasSize(1));

        RunActivitiesImpl v1 = release("1"); // the old worker still runs, as during a real switch
        pending = 0;
        reviewed = true;
        open.proposalDecided();
        statement.statementReviewed();

        finish(open);
        WorkflowStub.fromTyped(statement).getResult(Void.class);
        verify(v1).complete(item);
        verify(old, never()).complete(any());
        assertThat(failedTasks("open")).isEmpty();
        assertThat(failedTasks("statement")).isEmpty();
        assertThat(versionOf("open")).isEqualTo("1");
        assertThat(versionOf("statement")).isEqualTo("1");
    }

    @Test
    @DisplayName("a statement that waits for its review moves as well")
    void openStatement() {
        release("1");
        ImportWorkflow open = startImport("open");
        eventually(() -> assertThat(events("open", "", EventType.EVENT_TYPE_TIMER_STARTED)).hasSize(1));

        release("2");
        open.statementReviewed(); // checks again, but it is not done
        eventually(() -> assertThat(versionOf("open")).isEqualTo("2"));
        reviewed = true;
        open.statementReviewed();
        WorkflowStub.fromTyped(open).getResult(Void.class);
    }

    @Test
    @DisplayName("the check before a release runs on the new version, which is not current yet")
    void releaseCheck() {
        RunActivitiesImpl v1 = release("1");
        RunActivitiesImpl v2 = activities();
        start("2", RunWorkflowImpl.class, v2);
        waitForVersion("2");
        client.newWorkflowStub(ReleaseCheckWorkflow.class, WorkflowOptions.newBuilder().setTaskQueue(name).setWorkflowId(id("check"))
                .setVersioningOverride(new VersioningOverride.PinnedVersioningOverride(
                        new io.temporal.common.WorkerDeploymentVersion(name, "2"))).build()).check();
        verify(v2).countPendingProposals(any());
        verifyNoInteractions(v1);
    }

    @Test
    void halfAVersionIsAMistake() {
        assertThatIllegalStateException().isThrownBy(() -> TemporalConfig.version("finops", ""))
                .withMessageContaining("TEMPORAL_WORKER_BUILD_ID");
        assertThatIllegalStateException().isThrownBy(() -> TemporalConfig.version("", "1"));
        assertThat(TemporalConfig.version("", "")).isNull();
    }

    // ── Workers ───────────────────────────────────────────────────────

    /** Starts a worker the way the application does it, and sends it all new work. */
    private RunActivitiesImpl release(String buildId) {
        RunActivitiesImpl activities = activities();
        WorkerFactory factory = new TemporalConfig().workerFactory(client, OpenTelemetry.noop(), importActivities(), activities,
                name, 4, 4, name, buildId);
        workers.add(factory);
        factory.start();
        makeCurrent(buildId);
        return activities;
    }

    private WorkerFactory start(String buildId, Class<?> runWorkflow, RunActivitiesImpl activities,
                                WorkerInterceptorBase... interceptors) {
        WorkerFactory factory = WorkerFactory.newInstance(client,
                WorkerFactoryOptions.newBuilder().setWorkerInterceptors(interceptors).build());
        Worker worker = factory.newWorker(name, WorkerOptions.newBuilder()
                .setDeploymentOptions(TemporalConfig.version(buildId.isEmpty() ? "" : name, buildId)).build());
        worker.registerWorkflowImplementationTypes(runWorkflow, ImportWorkflowImpl.class,
                ReleaseCheckWorkflowImpl.class);
        worker.registerActivitiesImplementations(activities, importActivities());
        workers.add(factory);
        factory.start();
        return factory;
    }

    private RunActivitiesImpl activities() {
        RunActivitiesImpl activities = mock(RunActivitiesImpl.class, withSettings().withoutAnnotations());
        when(activities.countPendingProposals(any())).thenAnswer(call -> pending);
        when(activities.remind(any(), any())).thenAnswer(call -> due);
        return activities;
    }

    private ImportActivitiesImpl importActivities() {
        ImportActivitiesImpl activities = mock(ImportActivitiesImpl.class, withSettings().withoutAnnotations());
        when(activities.importFile(any())).thenAnswer(call -> reviewed);
        return activities;
    }

    /** Does something at the moment in which a workflow decides to move. */
    private static class BeforeMove extends WorkerInterceptorBase {
        private final Runnable action;

        BeforeMove(Runnable action) {
            this.action = action;
        }

        @Override
        public WorkflowInboundCallsInterceptor interceptWorkflow(WorkflowInboundCallsInterceptor next) {
            return new WorkflowInboundCallsInterceptorBase(next) {
                @Override
                public void init(WorkflowOutboundCallsInterceptor calls) {
                    super.init(new WorkflowOutboundCallsInterceptorBase(calls) {
                        @Override
                        public void continueAsNew(ContinueAsNewInput input) {
                            CompletableFuture.runAsync(action).join(); // clients are forbidden in the thread of a workflow
                            super.continueAsNew(input);
                        }
                    });
                }
            };
        }
    }

    // ── Workflows ─────────────────────────────────────────────────────

    private String id(String workflow) {
        return name + "-" + workflow;
    }

    private RunWorkflow startRun(String workflow) {
        RunWorkflow run = client.newWorkflowStub(RunWorkflow.class,
                WorkflowOptions.newBuilder().setTaskQueue(name).setWorkflowId(id(workflow)).build());
        WorkflowClient.start(run::reconcile, item, null);
        return run;
    }

    private ImportWorkflow startImport(String workflow) {
        ImportWorkflow statement = client.newWorkflowStub(ImportWorkflow.class,
                WorkflowOptions.newBuilder().setTaskQueue(name).setWorkflowId(id(workflow)).build());
        WorkflowClient.start(statement::importBatch, item);
        return statement;
    }

    /** The timer shows that the workflow waits. */
    private void waitForReview(RunActivitiesImpl activities) {
        eventually(() -> verify(activities).requestReview(any(), anyInt()));
        eventually(() -> assertThat(events("open", "", EventType.EVENT_TYPE_TIMER_STARTED)).hasSize(1));
    }

    private static void finish(RunWorkflow run) {
        try {
            WorkflowStub.fromTyped(run).getResult(30, TimeUnit.SECONDS, Void.class);
        } catch (TimeoutException e) {
            throw new AssertionError("The run does not finish", e);
        }
    }

    private List<HistoryEvent> events(String workflow, String runId, EventType type) {
        return history(workflow, runId, event -> event.getEventType() == type);
    }

    private List<HistoryEvent> history(String workflow, String runId, Predicate<HistoryEvent> filter) {
        return client.fetchHistory(id(workflow), runId.isEmpty() ? null : runId).getEvents().stream().filter(filter).toList();
    }

    private List<WorkflowTaskFailedCause> failedTasks(String workflow) {
        return failedTasks(workflow, "");
    }

    private List<WorkflowTaskFailedCause> failedTasks(String workflow, String runId) {
        return events(workflow, runId, EventType.EVENT_TYPE_WORKFLOW_TASK_FAILED).stream()
                .map(event -> event.getWorkflowTaskFailedEventAttributes().getCause()).toList();
    }

    private WorkflowExecutionInfo describe(String workflow) {
        return stubs.blockingStub().describeWorkflowExecution(DescribeWorkflowExecutionRequest.newBuilder()
                .setNamespace("default").setExecution(WorkflowExecution.newBuilder().setWorkflowId(id(workflow))).build())
                .getWorkflowExecutionInfo();
    }

    private boolean isOpen(String workflow) {
        return describe(workflow).getStatus() == WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING;
    }

    private String versionOf(String workflow) {
        return describe(workflow).getVersioningInfo().getDeploymentVersion().getBuildId();
    }

    // ── Versions ──────────────────────────────────────────────────────

    private void makeCurrent(String buildId) {
        waitForVersion(buildId);
        stubs.blockingStub().setWorkerDeploymentCurrentVersion(SetWorkerDeploymentCurrentVersionRequest.newBuilder()
                .setNamespace("default").setDeploymentName(name).setBuildId(buildId).build());
        // Until every queue knows it, a workflow that wakes up does not see the new version
        await().atMost(Duration.ofSeconds(30)).until(() -> stubs.blockingStub().describeWorkerDeployment(
                DescribeWorkerDeploymentRequest.newBuilder().setNamespace("default").setDeploymentName(name).build())
                .getWorkerDeploymentInfo().getRoutingConfigUpdateState() == RoutingConfigUpdateState.ROUTING_CONFIG_UPDATE_STATE_COMPLETED);
    }

    /** Temporal knows a version as soon as its first worker asks for work. */
    private void waitForVersion(String buildId) {
        await().atMost(Duration.ofSeconds(30)).ignoreExceptions()
                .until(() -> describeVersion(buildId).getTaskQueueInfosCount() == 2); // workflows and activities
    }

    private VersionDrainageStatus drainage(String buildId) {
        return describeVersion(buildId).getDrainageInfo().getStatus();
    }

    private WorkerDeploymentVersionInfo describeVersion(String buildId) {
        return stubs.blockingStub().describeWorkerDeploymentVersion(DescribeWorkerDeploymentVersionRequest.newBuilder()
                .setNamespace("default").setDeploymentVersion(WorkerDeploymentVersion.newBuilder()
                        .setDeploymentName(name).setBuildId(buildId)).build()).getWorkerDeploymentVersionInfo();
    }

    private static void eventually(ThrowingRunnable assertion) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(assertion);
    }
}
