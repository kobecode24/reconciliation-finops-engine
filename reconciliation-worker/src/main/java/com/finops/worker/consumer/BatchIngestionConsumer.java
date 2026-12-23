package com.finops.worker.consumer;

import com.finops.common.tenant.TenantContext;
import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.matching.Side;
import com.finops.worker.service.BatchRegistration;
import com.finops.worker.workflow.WorkflowStarter;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;

/** An uploaded file is waiting in the object storage. */
@Component
@RequiredArgsConstructor
public class BatchIngestionConsumer {

    private final BatchRegistration registration;
    private final WorkflowStarter workflows;

    @KafkaListener(topics = "finops.batch.ingestion")
    public void consume(ClaimCheckEvent event) {
        TenantContext.run(event.tenantId(), () -> {
            registration.register(ReconciliationBatch.builder()
                    .id(event.batchId())
                    .fileName(event.fileName())
                    .filePath(event.objectKey())
                    .fileType(event.fileType())
                    .fileSizeBytes(event.fileSizeBytes())
                    .uploadedBy(event.uploadedBy())
                    .accountId(event.accountId())
                    .side(event.side())
                    .openingBalance(event.openingBalance())
                    .closingBalance(event.closingBalance())
                    .build());
            // Also for a batch that is already known: maybe only this step failed the last time
            workflows.startImport(event.batchId());
        });
    }

    /** Mirrors {@code ClaimCheckEvent} of the gateway. */
    public record ClaimCheckEvent(UUID batchId, String tenantId, String fileName, String fileType, long fileSizeBytes,
                                  String objectKey, String uploadedBy, UUID accountId, Side side,
                                  BigDecimal openingBalance, BigDecimal closingBalance) {
    }
}
