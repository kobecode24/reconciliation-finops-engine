package com.finops.worker.consumer;

import com.finops.common.tenant.TenantContext;
import com.finops.worker.domain.entity.Account;
import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.repository.AccountRepository;
import com.finops.worker.matching.Side;
import com.finops.worker.service.BatchRegistration;
import com.finops.worker.workflow.WorkflowStarter;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/** Test data from the data synthesis service: a new account with a bank and a ledger file. */
@Component
@RequiredArgsConstructor
public class SyntheticFilesConsumer {

    /** Stands in for the uploader, so that any person may decide about the matches. */
    private static final String USER = "synthesis";

    private final AccountRepository accounts;
    private final BatchRegistration registration;
    private final WorkflowStarter workflows;

    @KafkaListener(topics = "synthesis.files.generated")
    public void consume(GeneratedFiles event) {
        TenantContext.run(event.tenantId(), () -> {
            UUID account = accounts.findByName(event.accountName()).orElseGet(() -> accounts.save(Account.builder()
                    .name(event.accountName()).currency(event.currency()).createdBy(USER).build())).getId();
            for (GeneratedFile file : event.files()) {
                registration.register(ReconciliationBatch.builder()
                        .id(file.batchId()).fileName(file.fileName()).filePath(file.objectKey())
                        .fileType("SYNTHETIC").fileSizeBytes(file.sizeBytes()).uploadedBy(USER)
                        .accountId(account).side(file.side()).autoReconcile(true).synthetic(true)
                        .build());
                workflows.startImport(file.batchId());
            }
        });
    }

    public record GeneratedFiles(String tenantId, String accountName, String currency, List<GeneratedFile> files) {
    }

    public record GeneratedFile(UUID batchId, Side side, String fileName, String objectKey, long sizeBytes) {
    }
}
