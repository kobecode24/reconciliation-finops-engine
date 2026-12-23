package com.finops.worker.workflow;

import com.finops.common.tenant.TenantContext;
import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.repository.BatchRepository;
import com.finops.worker.parser.StatementFormatException;
import com.finops.worker.service.RunService;
import com.finops.worker.service.StatementImportService;
import com.finops.worker.sftp.SftpPickup;
import io.temporal.activity.Activity;
import io.temporal.activity.ActivityExecutionContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;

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
            } else if (SftpPickup.USER.equals(imported.getUploadedBy())) {
                runs.startAutomatically(batch.id());
            }
        });
    }

    @Override
    public void markFailed(WorkItem batch, String message) {
        TenantContext.run(batch.tenantId(), () -> imports.markFailed(batch.id(), message));
    }
}
