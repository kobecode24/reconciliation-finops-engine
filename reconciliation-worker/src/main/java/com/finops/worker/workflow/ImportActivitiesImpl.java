package com.finops.worker.workflow;

import com.finops.common.tenant.TenantContext;
import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.repository.BatchRepository;
import com.finops.worker.parser.StatementFormatException;
import com.finops.worker.service.ConflictException;
import com.finops.worker.service.RunService;
import com.finops.worker.service.StatementImportService;
import io.temporal.activity.Activity;
import io.temporal.activity.ActivityExecutionContext;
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
    private final BatchRepository batches;
    private final RunService runs;

    @Override
    public void importFile(WorkItem batch) {
        ActivityExecutionContext context = Activity.getExecutionContext();
        TenantContext.run(batch.tenantId(), () -> {
            imports.markStarted(batch.id());
            try {
                imports.importFile(batch.id(), () -> context.heartbeat(null));
            } catch (StatementFormatException e) {
                throw Failures.userError(e.getMessage());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    @Override
    public void startRun(WorkItem batch) {
        TenantContext.run(batch.tenantId(), () -> {
            ReconciliationBatch imported = batches.findById(batch.id()).orElseThrow();
            if (imported.getAccountId() == null) {
                runs.startForSingleFile(batch.id());
            } else if (imported.isAutoReconcile()) {
                try {
                    runs.startAutomatically(imported.getAccountId());
                } catch (ConflictException e) {
                    // The other side is still missing, or its import has already started the run
                    log.info("No run for batch {}: {}", batch.id(), e.getMessage());
                }
            }
        });
    }

    @Override
    public void markFailed(WorkItem batch, String message) {
        TenantContext.run(batch.tenantId(), () -> imports.markFailed(batch.id(), message));
    }
}
