package com.finops.worker.system;

import com.google.protobuf.Timestamp;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.enums.v1.EventType;
import io.temporal.api.enums.v1.PendingActivityState;
import io.temporal.api.enums.v1.TaskQueueType;
import io.temporal.api.history.v1.HistoryEvent;
import io.temporal.api.taskqueue.v1.TaskQueue;
import io.temporal.api.workflow.v1.PendingActivityInfo;
import io.temporal.api.workflowservice.v1.DescribeTaskQueueRequest;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionRequest;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionResponse;
import io.temporal.api.workflowservice.v1.GetWorkflowExecutionHistoryRequest;
import io.temporal.api.workflowservice.v1.GetWorkflowExecutionHistoryResponse;
import io.temporal.api.workflowservice.v1.WorkflowServiceGrpc.WorkflowServiceBlockingStub;
import io.temporal.client.WorkflowClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * What Temporal knows about workflows. It knows all organizations, so ask it only about ids that the
 * database has shown to the caller. Only names of steps, times and counts leave this class: the
 * inputs, results and errors in a history can hold names and amounts.
 */
@Component
class TemporalQueries {

    private static final int SECONDS = 3;
    /** A run that waits for weeks begins a new history after every release. */
    private static final int MAX_HISTORIES = 20;
    private static final int MAX_PAGES = 20;

    private final WorkflowClient client;
    private final String taskQueue;

    TemporalQueries(WorkflowClient client, @Value("${temporal.task-queue}") String taskQueue) {
        this.client = client;
        this.taskQueue = taskQueue;
    }

    /**
     * One step of a workflow.
     *
     * @param startedAt  null while no worker has taken it
     * @param finishedAt null while it is not finished
     * @param attempts   1 if it worked at once
     */
    record Activity(String type, Instant scheduledAt, Instant startedAt, Instant finishedAt, int attempts, boolean failed) {
    }

    /** @return the steps in the order in which they began. Empty if Temporal does not know the workflow, or not any more */
    List<Activity> activities(String workflowId) {
        List<Activity> all = new ArrayList<>();
        String runId = "";
        for (int i = 0; i < MAX_HISTORIES; i++) {
            Optional<History> history = history(workflowId, runId);
            if (history.isEmpty()) {
                break;
            }
            all.addAll(0, history.get().activities());
            runId = history.get().before();
            if (runId.isEmpty()) {
                break;
            }
        }
        if (all.stream().anyMatch(activity -> activity.finishedAt() == null)) {
            addPending(workflowId, all);
        }
        return all;
    }

    /** Steps that wait for a worker or are running now. The history gets their start only when they are finished. */
    List<PendingActivityInfo> pending(String workflowId) {
        return describe(workflowId).map(DescribeWorkflowExecutionResponse::getPendingActivitiesList).orElse(List.of());
    }

    static boolean isRunning(PendingActivityInfo activity) {
        return activity.getState() == PendingActivityState.PENDING_ACTIVITY_STATE_STARTED;
    }

    /** How many steps wait for a free worker, in all organizations. */
    long waitingSteps() {
        return stub().describeTaskQueue(DescribeTaskQueueRequest.newBuilder()
                .setNamespace(client.getOptions().getNamespace())
                .setTaskQueue(TaskQueue.newBuilder().setName(taskQueue))
                .setTaskQueueType(TaskQueueType.TASK_QUEUE_TYPE_ACTIVITY)
                .setReportStats(true).build()).getStats().getApproximateBacklogCount();
    }

    /** Throws if Temporal does not answer. */
    void check() {
        stub().describeTaskQueue(DescribeTaskQueueRequest.newBuilder()
                .setNamespace(client.getOptions().getNamespace())
                .setTaskQueue(TaskQueue.newBuilder().setName(taskQueue)).build());
    }

    private record History(List<Activity> activities, String before) {
    }

    private Optional<History> history(String workflowId, String runId) {
        Map<Long, Activity> steps = new HashMap<>();
        List<Long> order = new ArrayList<>();
        String before = "";
        var request = GetWorkflowExecutionHistoryRequest.newBuilder()
                .setNamespace(client.getOptions().getNamespace())
                .setExecution(WorkflowExecution.newBuilder().setWorkflowId(workflowId).setRunId(runId));
        for (int page = 0; page < MAX_PAGES; page++) {
            GetWorkflowExecutionHistoryResponse answer;
            try {
                answer = stub().getWorkflowExecutionHistory(request.build());
            } catch (StatusRuntimeException e) {
                if (e.getStatus().getCode() == Status.Code.NOT_FOUND) {
                    return Optional.empty(); // it keeps finished workflows for 30 days
                }
                throw e;
            }
            for (HistoryEvent event : answer.getHistory().getEventsList()) {
                if (event.getEventType() == EventType.EVENT_TYPE_WORKFLOW_EXECUTION_STARTED) {
                    before = event.getWorkflowExecutionStartedEventAttributes().getContinuedExecutionRunId();
                }
                read(event, steps, order);
            }
            if (answer.getNextPageToken().isEmpty()) {
                break;
            }
            request.setNextPageToken(answer.getNextPageToken());
        }
        return Optional.of(new History(order.stream().map(steps::get).toList(), before));
    }

    private static void read(HistoryEvent event, Map<Long, Activity> steps, List<Long> order) {
        Instant time = instant(event.getEventTime());
        switch (event.getEventType()) {
            case EVENT_TYPE_ACTIVITY_TASK_SCHEDULED -> {
                String type = event.getActivityTaskScheduledEventAttributes().getActivityType().getName();
                steps.put(event.getEventId(), new Activity(type, time, null, null, 1, false));
                order.add(event.getEventId());
            }
            case EVENT_TYPE_ACTIVITY_TASK_STARTED -> {
                var started = event.getActivityTaskStartedEventAttributes();
                steps.computeIfPresent(started.getScheduledEventId(), (id, step) ->
                        new Activity(step.type(), step.scheduledAt(), time, null, started.getAttempt(), false));
            }
            case EVENT_TYPE_ACTIVITY_TASK_COMPLETED ->
                    finish(steps, event.getActivityTaskCompletedEventAttributes().getScheduledEventId(), time, false);
            case EVENT_TYPE_ACTIVITY_TASK_FAILED ->
                    finish(steps, event.getActivityTaskFailedEventAttributes().getScheduledEventId(), time, true);
            case EVENT_TYPE_ACTIVITY_TASK_TIMED_OUT ->
                    finish(steps, event.getActivityTaskTimedOutEventAttributes().getScheduledEventId(), time, true);
            case EVENT_TYPE_ACTIVITY_TASK_CANCELED ->
                    finish(steps, event.getActivityTaskCanceledEventAttributes().getScheduledEventId(), time, true);
            default -> { }
        }
    }

    private static void finish(Map<Long, Activity> steps, long id, Instant time, boolean failed) {
        steps.computeIfPresent(id, (key, step) ->
                new Activity(step.type(), step.scheduledAt(), step.startedAt(), time, step.attempts(), failed));
    }

    private void addPending(String workflowId, List<Activity> steps) {
        for (PendingActivityInfo pending : pending(workflowId)) {
            for (int i = 0; i < steps.size(); i++) {
                Activity step = steps.get(i);
                if (step.finishedAt() == null && step.type().equals(pending.getActivityType().getName())) {
                    steps.set(i, new Activity(step.type(), step.scheduledAt(),
                            pending.hasLastStartedTime() ? instant(pending.getLastStartedTime()) : null, null,
                            Math.max(1, pending.getAttempt()), false));
                }
            }
        }
    }

    private Optional<DescribeWorkflowExecutionResponse> describe(String workflowId) {
        try {
            return Optional.of(stub().describeWorkflowExecution(DescribeWorkflowExecutionRequest.newBuilder()
                    .setNamespace(client.getOptions().getNamespace())
                    .setExecution(WorkflowExecution.newBuilder().setWorkflowId(workflowId)).build()));
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.NOT_FOUND) {
                return Optional.empty();
            }
            throw e;
        }
    }

    private WorkflowServiceBlockingStub stub() {
        return client.getWorkflowServiceStubs().blockingStub().withDeadlineAfter(SECONDS, TimeUnit.SECONDS);
    }

    private static Instant instant(Timestamp time) {
        return Instant.ofEpochSecond(time.getSeconds(), time.getNanos());
    }
}
