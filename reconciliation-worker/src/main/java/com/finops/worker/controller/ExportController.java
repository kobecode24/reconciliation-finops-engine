package com.finops.worker.controller;

import com.finops.worker.domain.entity.ReconciliationRun;
import com.finops.worker.domain.repository.BatchRepository;
import com.finops.worker.domain.repository.RunRepository;
import com.finops.worker.report.ReportService;
import com.finops.worker.service.BusyException;
import com.finops.worker.service.EventPublisher;
import com.finops.worker.service.NotFoundException;
import com.finops.worker.storage.ObjectStorage;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Downloads. Every one of them is written to the audit log before the first byte is sent. They go
 * directly to the browser, because a file can have a million rows.
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
class ExportController {

    /** A long export keeps a database connection until the browser has read everything. The other pages need some too. */
    private static final int AT_THE_SAME_TIME = 3;

    private final Semaphore free = new Semaphore(AT_THE_SAME_TIME);
    private final RunRepository runs;
    private final BatchRepository batches;
    private final ReportService reports;
    private final ObjectStorage storage;
    private final EventPublisher events;
    private final TransactionTemplate transaction;

    /** After the sign-off this is the stored file, exactly as it was signed. */
    @GetMapping(value = "/runs/{id}/report.pdf", produces = "application/pdf")
    void pdf(@PathVariable UUID id, @CurrentUser String user, HttpServletResponse response) throws IOException {
        ReconciliationRun run = runs.findById(id).orElseThrow(() -> new NotFoundException("Run"));
        if (run.getReportKey() == null) {
            byte[] report = reports.pdf(id);
            download(response, "ReconciliationRun", id, "reconciliation-" + id + ".pdf", user).write(report);
            return;
        }
        try (InputStream stored = storage.open(run.getReportKey())) {
            stored.transferTo(download(response, "ReconciliationRun", id, "reconciliation-" + id + ".pdf", user));
        }
    }

    @GetMapping(value = "/runs/{id}/report.xlsx", produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    void xlsx(@PathVariable UUID id, @CurrentUser String user, HttpServletResponse response) throws IOException {
        if (!runs.existsById(id)) {
            throw new NotFoundException("Run");
        }
        inTurn(() -> reports.xlsx(id, download(response, "ReconciliationRun", id, "reconciliation-" + id + ".xlsx", user)));
    }

    @GetMapping(value = "/batches/{id}/export.csv", produces = "text/csv;charset=UTF-8")
    void csv(@PathVariable UUID id, @CurrentUser String user, HttpServletResponse response) throws IOException {
        if (!batches.existsById(id)) {
            throw new NotFoundException("Batch");
        }
        inTurn(() -> reports.csv(id, download(response, "ReconciliationBatch", id, "batch-" + id + ".csv", user)));
    }

    private interface Export {
        void run() throws IOException;
    }

    private void inTurn(Export export) throws IOException {
        try {
            if (!free.tryAcquire(10, TimeUnit.SECONDS)) {
                throw new BusyException("Others are downloading at the moment. Try again in a minute");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusyException("The server is stopping");
        }
        try {
            export.run();
        } finally {
            free.release();
        }
    }

    private OutputStream download(HttpServletResponse response, String entityType, UUID id, String fileName, String user)
            throws IOException {
        transaction.executeWithoutResult(status -> events.audit("REPORT_DOWNLOADED", EventPublisher.Action.FILE_DOWNLOAD,
                entityType, id, user, null, Map.of("fileName", fileName)));
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(fileName).build().toString());
        response.setContentType(switch (fileName.substring(fileName.lastIndexOf('.'))) {
            case ".pdf" -> "application/pdf";
            case ".csv" -> "text/csv;charset=UTF-8";
            default -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        });
        return response.getOutputStream();
    }
}
