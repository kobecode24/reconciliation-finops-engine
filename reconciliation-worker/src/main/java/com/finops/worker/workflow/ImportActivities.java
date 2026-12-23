package com.finops.worker.workflow;

import io.temporal.activity.ActivityInterface;

@ActivityInterface(namePrefix = "Import")
public interface ImportActivities {

    void importFile(WorkItem batch);

    /**
     * Reconciles a file that holds both sides, or the account of a file that nobody uploaded by hand.
     * Otherwise a user starts the run.
     */
    void startRun(WorkItem batch);

    void markFailed(WorkItem batch, String message);
}
