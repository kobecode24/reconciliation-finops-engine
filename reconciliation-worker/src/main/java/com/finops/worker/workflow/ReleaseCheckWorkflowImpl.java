package com.finops.worker.workflow;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.VersioningBehavior;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowVersioningBehavior;

import java.time.Duration;
import java.util.UUID;

public class ReleaseCheckWorkflowImpl implements ReleaseCheckWorkflow {

    private static final WorkItem NOTHING = new WorkItem("release-check", new UUID(0, 0));

    private final RunActivities activities = Workflow.newActivityStub(RunActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofMinutes(1))
                    .setRetryOptions(Retries.FOR_TEN_MINUTES)
                    .build());

    @Override
    @WorkflowVersioningBehavior(VersioningBehavior.PINNED)
    public void check() {
        activities.countPendingProposals(NOTHING);
    }
}
