package com.finops.worker.workflow;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Workflow;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

public class RunWorkflowImpl implements RunWorkflow {

    /** Also without a signal the database is checked this often, in case one got lost. */
    private static final Duration CHECK_INTERVAL = Duration.ofHours(6);
    private static final int MAX_REMINDERS = 60;

    private final RunActivities activities = Workflow.newActivityStub(RunActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofMinutes(1))
                    .setRetryOptions(Retries.FOR_TEN_MINUTES)
                    .build());

    private final RunActivities longActivities = Workflow.newActivityStub(RunActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofHours(1))
                    .setHeartbeatTimeout(Heartbeat.TIMEOUT)
                    .setRetryOptions(Retries.FOR_TEN_MINUTES)
                    .build());

    /** The run does not depend on the model, so it does not wait long for it. */
    private final RunActivities modelActivities = Workflow.newActivityStub(RunActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofHours(1))
                    .setHeartbeatTimeout(Heartbeat.TIMEOUT)
                    .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(3).build())
                    .build());

    private boolean decided;

    @Override
    public void reconcile(WorkItem run) {
        try {
            longActivities.match(run);
            askModel(run);
            waitForDecisions(run);
            activities.complete(run);
        } catch (ActivityFailure e) {
            activities.markFailed(run, Failures.message(e));
            throw e;
        }
        remind(run);
    }

    private void askModel(WorkItem run) {
        try {
            modelActivities.suggest(run);
        } catch (ActivityFailure e) {
            // Without the model the items simply stay open
            Workflow.getLogger(RunWorkflowImpl.class).warn("No suggestions for run {}", run.id(), e);
        }
    }

    private void waitForDecisions(WorkItem run) {
        int pending = activities.countPendingProposals(run);
        if (pending > 0) {
            activities.requestReview(run, pending);
        }
        while (pending > 0) {
            Workflow.await(CHECK_INTERVAL, () -> decided);
            decided = false;
            pending = activities.countPendingProposals(run);
        }
    }

    private void remind(WorkItem run) {
        LocalDate next = activities.remind(run, today());
        for (int i = 0; i < MAX_REMINDERS && next != null; i++) {
            LocalDate day = next.isAfter(today()) ? next : today().plusDays(1);
            Workflow.sleep(Duration.between(now(), day.atStartOfDay(ZoneOffset.UTC).plusHours(7).toInstant()));
            next = activities.remind(run, today());
        }
    }

    @Override
    public void proposalDecided() {
        decided = true;
    }

    /** The clock of the workflow, which gives the same time when it is replayed. */
    private static Instant now() {
        return Instant.ofEpochMilli(Workflow.currentTimeMillis());
    }

    private static LocalDate today() {
        return LocalDate.ofInstant(now(), ZoneOffset.UTC);
    }
}
