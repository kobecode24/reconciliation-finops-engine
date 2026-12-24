package com.finops.worker.workflow;

import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * One reconciliation run: match, ask the model about the rest, wait for people to decide, and
 * then remind of open items until none is left.
 */
@WorkflowInterface
public interface RunWorkflow {

    /** @param progress null at the start, otherwise where another version of the worker stopped */
    @WorkflowMethod
    void reconcile(WorkItem run, RunProgress progress);

    /**
     * Somebody decided on a proposal. The decision itself is already in the database. Also wakes up
     * a run that only reminds, so that it moves to a new version of the worker at once.
     */
    @SignalMethod
    void proposalDecided();
}
