package com.finops.worker.workflow;

import io.temporal.activity.ActivityInterface;

@ActivityInterface(namePrefix = "Import")
public interface ImportActivities {

    void importFile(WorkItem batch);

    /**
     * Reconciles a file that holds both sides, or the account of a file that came over SFTP. For an
     * uploaded statement a user starts the run.
     */
    void startRun(WorkItem batch);

    void markFailed(WorkItem batch, String message);
}
