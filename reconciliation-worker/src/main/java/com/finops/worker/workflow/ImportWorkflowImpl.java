package com.finops.worker.workflow;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Workflow;

import java.time.Duration;

public class ImportWorkflowImpl implements ImportWorkflow {

    /** A signal can get lost, so the database is asked from time to time. */
    private static final Duration CHECK_INTERVAL = Duration.ofHours(6);

    private static final RetryOptions RETRIES = RetryOptions.newBuilder().setMaximumAttempts(5).build();

    private final ImportActivities activities = Workflow.newActivityStub(ImportActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofMinutes(1))
                    .setRetryOptions(RETRIES)
                    .build());

    private final ImportActivities longActivities = Workflow.newActivityStub(ImportActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofHours(1))
                    .setHeartbeatTimeout(Heartbeat.TIMEOUT)
                    .setRetryOptions(RETRIES)
                    .build());

    private boolean reviewed;

    @Override
    public void importBatch(WorkItem batch) {
        try {
            // Imports that were started before this could happen have no result
            while (Boolean.FALSE.equals(longActivities.importFile(batch))) {
                Workflow.await(CHECK_INTERVAL, () -> reviewed);
                reviewed = false;
            }
            activities.startRun(batch);
        } catch (ActivityFailure e) {
            activities.markFailed(batch, Failures.message(e));
            throw e;
        }
    }

    @Override
    public void statementReviewed() {
        reviewed = true;
    }
}
