package com.finops.worker.workflow;

import com.finops.common.tenant.TenantContext;
import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.enums.BatchStatus;
import com.finops.worker.domain.repository.BatchRepository;
import com.finops.worker.parser.StatementFormatException;
import com.finops.worker.service.ConflictException;
import com.finops.worker.service.RunService;
import com.finops.worker.service.StatementDraftService;
import com.finops.worker.service.StatementImportService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;

@Slf4j
@Component
@RequiredArgsConstructor
public class ImportActivitiesImpl implements ImportActivities {

    private final StatementImportService imports;
    private final StatementDraftService drafts;
    private final BatchRepository batches;
    private final RunService runs;

    @Override
    public Boolean importFile(WorkItem batch) {
        return Heartbeat.during(() -> TenantContext.call(batch.tenantId(), () -> {
            imports.markStarted(batch.id());
            try {
                drafts.prepare(batch.id());
                return imports.importFile(batch.id()) != BatchStatus.NEEDS_REVIEW;
            } catch (StatementFormatException e) {
                throw Failures.userError(e.getMessage());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }));
    }

    @Override
    public void startRun(WorkItem batch) {
        TenantContext.run(batch.tenantId(), () -> {
            ReconciliationBatch imported = batches.findById(batch.id()).orElseThrow();
            if (imported.getStatus() != BatchStatus.IMPORTED) {
                return; // discarded after the review
            }
            if (imported.getAccountId() == null) {
                runs.startForSingleFile(batch.id());
            } else if (imported.isAutoReconcile()) {
                try {
                    runs.startAutomatically(batch.id());
                } catch (ConflictException e) {
                    // The other side is still missing, or its import has already started the run
                    log.info("No run for batch {}: {}", batch.id(), e.getMessage());
                }
            }
        });
    }

    @Override
    public void markFailed(WorkItem batch, String message) {
        TenantContext.run(batch.tenantId(), () -> imports.markFailed(batch.id(), message, !Failures.INTERNAL.equals(message)));
    }
}
