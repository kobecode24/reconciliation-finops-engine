package com.finops.worker.workflow;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Workflow;

import java.time.Duration;

public class ImportWorkflowImpl implements ImportWorkflow {

    private final ImportActivities activities = Workflow.newActivityStub(ImportActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofHours(1))
                    .setHeartbeatTimeout(Duration.ofMinutes(2))
                    .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(5).build())
                    .build());

    @Override
    public void importBatch(WorkItem batch) {
        try {
            activities.importFile(batch);
            activities.startRun(batch);
        } catch (ActivityFailure e) {
            activities.markFailed(batch, Failures.message(e));
            throw e;
        }
    }
}
