package com.finops.worker.consumer;

import com.finops.common.tenant.TenantContext;
import com.finops.worker.service.EventPublisher;
import com.finops.worker.workflow.WorkItem;
import com.finops.worker.workflow.WorkflowStarter;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Starts the workflow of a new run. */
@Component
@RequiredArgsConstructor
public class RunRequestConsumer {

    private final WorkflowStarter workflows;

    @KafkaListener(topics = EventPublisher.RUN_TOPIC)
    public void consume(WorkItem run) {
        TenantContext.run(run.tenantId(), () -> workflows.startRun(run.id()));
    }
}
