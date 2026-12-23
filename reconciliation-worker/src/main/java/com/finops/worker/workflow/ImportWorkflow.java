package com.finops.worker.workflow;

import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/** Reads one uploaded file. A file that holds both sides is reconciled right away. */
@WorkflowInterface
public interface ImportWorkflow {

    @WorkflowMethod
    void importBatch(WorkItem batch);

    /** Somebody checked the rows of a PDF. They are already in the database. */
    @SignalMethod
    void statementReviewed();
}
