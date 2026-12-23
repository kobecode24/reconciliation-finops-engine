package com.finops.worker.workflow;

import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/** Reads one uploaded file. A file that holds both sides is reconciled right away. */
@WorkflowInterface
public interface ImportWorkflow {

    @WorkflowMethod
    void importBatch(WorkItem batch);
}
