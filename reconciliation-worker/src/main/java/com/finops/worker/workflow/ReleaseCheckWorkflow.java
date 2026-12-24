package com.finops.worker.workflow;

import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * Runs once on every new version of the worker before it gets real work. A version that cannot reach the
 * database is not released.
 */
@WorkflowInterface
public interface ReleaseCheckWorkflow {

    @WorkflowMethod
    void check();
}
