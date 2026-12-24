package com.finops.worker.workflow;

import com.finops.common.tenant.TenantContext;
import io.temporal.api.enums.v1.WorkflowIdConflictPolicy;
import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

/** Starts and informs the workflows of the current tenant. */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkflowStarter {

    private final WorkflowClient client;

    @Value("${temporal.task-queue}")
    private String taskQueue;

    public void startImport(UUID batchId) {
        WorkItem batch = new WorkItem(TenantContext.require(), batchId);
        start(() -> WorkflowClient.start(
                client.newWorkflowStub(ImportWorkflow.class, options("import-" + batchId))::importBatch, batch));
    }

    public void startRun(UUID runId) {
        WorkItem run = new WorkItem(TenantContext.require(), runId);
        start(() -> WorkflowClient.start(
                client.newWorkflowStub(RunWorkflow.class, options("run-" + runId))::reconcile, run, null));
    }

    public void statementReviewed(UUID batchId) {
        afterCommit(() -> signal(client.newWorkflowStub(ImportWorkflow.class, "import-" + batchId)::statementReviewed, batchId));
    }

    /** Sent after the current transaction. The workflow checks the database from time to time, so a lost signal only costs time. */
    public void proposalDecided(UUID runId) {
        afterCommit(() -> signal(client.newWorkflowStub(RunWorkflow.class, "run-" + runId)::proposalDecided, runId));
    }

    private static void signal(Runnable signal, UUID id) {
        try {
            signal.run();
        } catch (WorkflowNotFoundException e) {
            log.debug("{} has no running workflow", id); // migrated or long finished
        } catch (RuntimeException e) {
            log.warn("The workflow of {} was not informed: {}", id, e.getMessage());
        }
    }

    /** The id makes sure that nothing is started twice, however often the event is delivered. */
    private WorkflowOptions options(String id) {
        return WorkflowOptions.newBuilder()
                .setTaskQueue(taskQueue)
                .setWorkflowId(id)
                .setWorkflowIdConflictPolicy(WorkflowIdConflictPolicy.WORKFLOW_ID_CONFLICT_POLICY_USE_EXISTING)
                .setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_REJECT_DUPLICATE)
                .build();
    }

    private static void start(Runnable start) {
        try {
            start.run();
        } catch (WorkflowExecutionAlreadyStarted e) {
            log.debug("Workflow {} was already started", e.getExecution().getWorkflowId());
        }
    }

    private static void afterCommit(Runnable work) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            work.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                work.run();
            }
        });
    }
}
