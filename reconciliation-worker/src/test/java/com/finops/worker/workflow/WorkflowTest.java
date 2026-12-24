package com.finops.worker.workflow;

import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowFailedException;
import io.temporal.client.WorkflowOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.testing.WorkflowReplayer;
import io.temporal.worker.Worker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.stubbing.Answer;
import org.mockito.InOrder;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/** The order of the steps and the timers. Temporal's test server skips the waiting time. */
class WorkflowTest {

    private static final WorkItem ITEM = new WorkItem("acme", UUID.randomUUID());

    private final TestWorkflowEnvironment server = TestWorkflowEnvironment.newInstance();
    private final ImportActivities imports = mock(ImportActivities.class, withSettings().withoutAnnotations());
    private final RunActivities runs = mock(RunActivities.class, withSettings().withoutAnnotations());

    @BeforeEach
    void start() {
        when(imports.importFile(any())).thenReturn(true);
        Worker worker = server.newWorker("q");
        worker.registerWorkflowImplementationTypes(ImportWorkflowImpl.class, RunWorkflowImpl.class);
        worker.registerActivitiesImplementations(imports, runs);
        server.start();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void importThenRun() {
        workflow(ImportWorkflow.class).importBatch(ITEM);
        InOrder order = inOrder(imports);
        order.verify(imports).importFile(ITEM);
        order.verify(imports).startRun(ITEM);
        verify(imports, never()).markFailed(any(), any());
    }

    @Test
    @DisplayName("a statement with doubts is read again after the review, also if the signal is lost")
    void importWaitsForTheReview() {
        when(imports.importFile(any())).thenReturn(false, false, true);
        ImportWorkflow workflow = workflow(ImportWorkflow.class);
        WorkflowClient.start(workflow::importBatch, ITEM);
        workflow.statementReviewed();
        io.temporal.client.WorkflowStub.fromTyped(workflow).getResult(Void.class);
        verify(imports, times(3)).importFile(ITEM);
        verify(imports).startRun(ITEM);
    }

    @Test
    void errorOfTheUserIsShownAndNotRetried() {
        doThrow(Failures.userError("Line 2: wrong")).when(imports).importFile(any());
        assertThatThrownBy(() -> workflow(ImportWorkflow.class).importBatch(ITEM)).isInstanceOf(WorkflowFailedException.class);
        verify(imports, times(1)).importFile(any());
        verify(imports).markFailed(ITEM, "Line 2: wrong");
    }

    @Test
    void internalErrorIsRetriedAndItsDetailsAreNotShown() {
        doThrow(new IllegalStateException("password=...")).when(imports).importFile(any());
        assertThatThrownBy(() -> workflow(ImportWorkflow.class).importBatch(ITEM)).isInstanceOf(WorkflowFailedException.class);
        verify(imports, times(Retries.ATTEMPTS)).importFile(any());
        verify(imports).markFailed(eq(ITEM), contains("Internal error"));
    }

    @Test
    void runWithoutProposals() {
        workflow(RunWorkflow.class).reconcile(ITEM, null);
        InOrder order = inOrder(runs);
        order.verify(runs).match(ITEM);
        order.verify(runs).suggest(ITEM);
        order.verify(runs).complete(ITEM);
        verify(runs, never()).requestReview(any(), anyInt());
    }

    @Test
    void runThatIsTooLargeFailsAtOnceWithTheReason() {
        doThrow(Failures.userError("There are 5,000 open transactions")).when(runs).match(any());
        assertThatThrownBy(() -> workflow(RunWorkflow.class).reconcile(ITEM, null)).isInstanceOf(WorkflowFailedException.class);
        verify(runs, times(1)).match(any());
        verify(runs).markFailed(ITEM, "There are 5,000 open transactions");
    }

    @Test
    @DisplayName("the database is away for longer than the matching waits: the run is still marked as failed, or it would block its account")
    void longOutageDuringTheMatching() {
        doThrow(new IllegalStateException("no database")).when(runs).match(any());
        doAnswer(failing(3 * Retries.ATTEMPTS)).when(runs).markFailed(any(), any());
        assertThatThrownBy(() -> workflow(RunWorkflow.class).reconcile(ITEM, null)).isInstanceOf(WorkflowFailedException.class);
        verify(runs, times(3 * Retries.ATTEMPTS + 1)).markFailed(eq(ITEM), contains("Internal error"));
    }

    @Test
    @DisplayName("the database is away for an hour during a review: the review goes on afterwards")
    void longOutageDuringTheReview() {
        AtomicInteger calls = new AtomicInteger();
        doAnswer(call -> {
            int number = calls.getAndIncrement();
            if (number > 0 && number <= 5 * Retries.ATTEMPTS) {
                throw new IllegalStateException("no database");
            }
            return number == 0 ? 1 : 0;
        }).when(runs).countPendingProposals(any());
        workflow(RunWorkflow.class).reconcile(ITEM, null);
        verify(runs).complete(ITEM);
        verify(runs, never()).markFailed(any(), any());
    }

    /** Works only after so many calls. */
    private static Answer<Void> failing(int times) {
        AtomicInteger calls = new AtomicInteger();
        return call -> {
            if (calls.getAndIncrement() < times) {
                throw new IllegalStateException("no database");
            }
            return null;
        };
    }

    @Test
    void runGoesOnWithoutTheModel() {
        doThrow(new IllegalStateException("model is down")).when(runs).suggest(any());
        workflow(RunWorkflow.class).reconcile(ITEM, null);
        verify(runs).complete(ITEM);
        verify(runs, never()).markFailed(any(), any());
    }

    @Test
    void runWaitsForEveryDecision() {
        when(runs.countPendingProposals(any())).thenReturn(2, 1, 0);
        RunWorkflow workflow = workflow(RunWorkflow.class);
        WorkflowClient.start(workflow::reconcile, ITEM, null);
        workflow.proposalDecided();
        workflow.proposalDecided();
        finish(workflow);
        verify(runs).requestReview(ITEM, 2);
        verify(runs).complete(ITEM);
    }

    @Test
    @DisplayName("a lost signal does not block the run: the database is checked every few hours")
    void lostSignal() {
        when(runs.countPendingProposals(any())).thenReturn(1, 1, 0);
        workflow(RunWorkflow.class).reconcile(ITEM, null); // no signal at all
        verify(runs, atLeast(3)).countPendingProposals(ITEM);
        verify(runs).complete(ITEM);
    }

    @Test
    @DisplayName("reminders come on the due dates until no item is open")
    void reminders() {
        LocalDate start = LocalDate.ofInstant(Instant.ofEpochMilli(server.currentTimeMillis()), ZoneOffset.UTC);
        LocalDate due = start.plusDays(7);
        when(runs.remind(any(), any())).thenReturn(due, due, null);

        workflow(RunWorkflow.class).reconcile(ITEM, null);

        verify(runs).remind(ITEM, start);
        verify(runs).remind(ITEM, due);
        verify(runs).remind(ITEM, due.plusDays(1)); // still open: again on the next day
    }

    @Test
    @DisplayName("the history of a run can be replayed, so the workflow is deterministic")
    void replay() throws Exception {
        when(runs.countPendingProposals(any())).thenReturn(1, 0);
        when(runs.remind(any(), any())).thenReturn(LocalDate.now(ZoneOffset.UTC).plusDays(3), (LocalDate) null);
        String id = UUID.randomUUID().toString();
        server.getWorkflowClient().newWorkflowStub(RunWorkflow.class, options(id)).reconcile(ITEM, null);
        WorkflowReplayer.replayWorkflowExecution(
                server.getWorkflowClient().fetchHistory(id), RunWorkflowImpl.class);
        assertThat(server.getWorkflowClient().fetchHistory(id).getEvents()).isNotEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"review", "reminders", "import"})
    @DisplayName("histories that were open before there were versions of the worker stay valid")
    void openBeforeVersions(String history) {
        assertThatCode(() -> WorkflowReplayer.replayWorkflowExecutionFromResource(
                "workflow/" + history + "-before-versions.json", RunWorkflowImpl.class, ImportWorkflowImpl.class))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("a decision during the reminders, for example to undo a match, does not remind earlier")
    void decisionBetweenReminders() {
        LocalDate start = LocalDate.ofInstant(Instant.ofEpochMilli(server.currentTimeMillis()), ZoneOffset.UTC);
        LocalDate due = start.plusDays(7);
        when(runs.remind(any(), any())).thenReturn(due, (LocalDate) null);
        RunWorkflow workflow = workflow(RunWorkflow.class);
        WorkflowClient.start(workflow::reconcile, ITEM, null);
        server.sleep(Duration.ofDays(2));
        workflow.proposalDecided();
        finish(workflow);
        verify(runs).remind(ITEM, start);
        verify(runs).remind(ITEM, due);
        verify(runs, times(2)).remind(any(), any());
    }

    private static void finish(RunWorkflow workflow) {
        io.temporal.client.WorkflowStub.fromTyped(workflow).getResult(Void.class);
    }

    private <T> T workflow(Class<T> type) {
        return server.getWorkflowClient().newWorkflowStub(type, options(UUID.randomUUID().toString()));
    }

    private static WorkflowOptions options(String id) {
        return WorkflowOptions.newBuilder().setTaskQueue("q").setWorkflowId(id)
                .setWorkflowExecutionTimeout(Duration.ofDays(365)).build();
    }
}
