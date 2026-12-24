package com.finops.worker.workflow;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.VersioningBehavior;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowVersioningBehavior;

import java.time.Duration;

public class ImportWorkflowImpl implements ImportWorkflow {

    /** A signal can get lost, so the database is asked from time to time. */
    private static final Duration CHECK_INTERVAL = Duration.ofHours(6);

    private final ImportActivities activities = Workflow.newActivityStub(ImportActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofMinutes(1))
                    .setRetryOptions(Retries.FOR_TEN_MINUTES)
                    .build());

    /** Reporting a failure must not end because of an outage. */
    private final ImportActivities patientActivities = Workflow.newActivityStub(ImportActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofMinutes(1))
                    .setRetryOptions(Retries.UNTIL_IT_WORKS)
                    .build());

    private final ImportActivities longActivities = Workflow.newActivityStub(ImportActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofHours(1))
                    .setHeartbeatTimeout(Heartbeat.TIMEOUT)
                    .setRetryOptions(Retries.FOR_TEN_MINUTES)
                    .build());

    private boolean reviewed;

    @Override
    @WorkflowVersioningBehavior(VersioningBehavior.PINNED)
    public void importBatch(WorkItem batch) {
        try {
            // Imports that were started before this could happen have no result
            while (Boolean.FALSE.equals(longActivities.importFile(batch))) {
                Workflow.await(CHECK_INTERVAL, () -> reviewed);
                reviewed = false;
                Versions.moveToNewest(batch);
            }
            activities.startRun(batch);
        } catch (ActivityFailure e) {
            patientActivities.markFailed(batch, Failures.message(e));
            throw e;
        }
    }

    @Override
    public void statementReviewed() {
        reviewed = true;
    }
}
