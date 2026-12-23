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

    @WorkflowMethod
    void reconcile(WorkItem run);

    /** Somebody decided on a proposal. The decision itself is already in the database. */
    @SignalMethod
    void proposalDecided();
}
