package com.finops.worker.workflow;

import io.temporal.activity.ActivityInterface;

import java.time.LocalDate;

@ActivityInterface(namePrefix = "Run")
public interface RunActivities {

    void match(WorkItem run);

    /** Asks the language model about items the rules could not match. */
    void suggest(WorkItem run);

    int countPendingProposals(WorkItem run);

    void requestReview(WorkItem run, int proposals);

    void complete(WorkItem run);

    void markFailed(WorkItem run, String message);

    /** @return the next due date of an open item, null if none is left */
    LocalDate remind(WorkItem run, LocalDate today);
}
