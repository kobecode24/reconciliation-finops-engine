package com.finops.worker.workflow;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.common.VersioningBehavior;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowVersioningBehavior;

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

    /** Waiting and reporting a failure must not end because of an outage. */
    private final RunActivities patientActivities = Workflow.newActivityStub(RunActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofMinutes(1))
                    .setRetryOptions(Retries.UNTIL_IT_WORKS)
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
    @WorkflowVersioningBehavior(VersioningBehavior.PINNED)
    public void reconcile(WorkItem run, RunProgress progress) {
        if (progress != null && progress.step() == RunProgress.Step.REMINDERS) {
            remind(run, progress.nextReminder(), progress.reminders());
            return;
        }
        try {
            if (progress == null) {
                longActivities.match(run);
                askModel(run);
            }
            waitForDecisions(run);
            activities.complete(run);
        } catch (ActivityFailure e) {
            patientActivities.markFailed(run, Failures.message(e));
            throw e;
        }
        remind(run, nextReminder(patientActivities.remind(run, today())), 0);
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
        int pending = patientActivities.countPendingProposals(run);
        if (pending > 0) {
            activities.requestReview(run, pending);
        }
        while (pending > 0) {
            pause(CHECK_INTERVAL);
            Versions.moveToNewest(run, RunProgress.REVIEW);
            pending = patientActivities.countPendingProposals(run);
        }
    }

    private void remind(WorkItem run, LocalDate day, int sent) {
        // Runs that reminded before there were versions sleep until the day, and their history has to stay valid.
        // Can go when none of them is open any more
        boolean sleeps = Workflow.getVersion("wake-up-between-reminders", Workflow.DEFAULT_VERSION, 1) == Workflow.DEFAULT_VERSION;
        while (day != null && sent < MAX_REMINDERS) {
            Instant time = day.atStartOfDay(ZoneOffset.UTC).plusHours(7).toInstant();
            while (now().isBefore(time)) {
                Duration rest = Duration.between(now(), time);
                if (sleeps) {
                    Workflow.sleep(rest);
                } else {
                    pause(rest.compareTo(CHECK_INTERVAL) < 0 ? rest : CHECK_INTERVAL);
                }
                Versions.moveToNewest(run, new RunProgress(RunProgress.Step.REMINDERS, day, sent));
            }
            day = nextReminder(patientActivities.remind(run, today()));
            sent++;
        }
    }

    /** On the due date, and after that every day. */
    private static LocalDate nextReminder(LocalDate due) {
        return due == null || due.isAfter(today()) ? due : today().plusDays(1);
    }

    /** Ends early if somebody decides. */
    private void pause(Duration duration) {
        Workflow.await(duration, () -> decided);
        decided = false;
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
