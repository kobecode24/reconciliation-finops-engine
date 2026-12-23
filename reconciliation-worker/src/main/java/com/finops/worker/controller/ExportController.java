package com.finops.worker.controller;

import com.finops.worker.domain.entity.ReconciliationRun;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.repository.BatchRepository;
import com.finops.worker.domain.repository.RunRepository;
import com.finops.worker.domain.repository.TransactionRepository;
import com.finops.worker.report.ReportService;
import com.finops.worker.service.EventPublisher;
import com.finops.worker.service.NotFoundException;
import com.finops.worker.storage.ObjectStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Downloads. Every one of them is written to the audit log. */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@Transactional
public class ExportController {

    private static final MediaType XLSX =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final RunRepository runs;
    private final BatchRepository batches;
    private final TransactionRepository transactions;
    private final ReportService reports;
    private final ObjectStorage storage;
    private final EventPublisher events;

    /** After the sign-off this is the stored file, exactly as it was signed. */
    @GetMapping("/runs/{id}/report.pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID id, @CurrentUser String user) throws IOException {
        ReconciliationRun run = runs.findById(id).orElseThrow(() -> new NotFoundException("Run"));
        byte[] content;
        if (run.getReportKey() == null) {
            content = reports.pdf(id);
        } else {
            try (InputStream stored = storage.open(run.getReportKey())) {
                content = stored.readAllBytes();
            }
        }
        return download("ReconciliationRun", id, "reconciliation-" + id + ".pdf", MediaType.APPLICATION_PDF, content, user);
    }

    @GetMapping("/runs/{id}/report.xlsx")
    public ResponseEntity<byte[]> xlsx(@PathVariable UUID id, @CurrentUser String user) {
        return download("ReconciliationRun", id, "reconciliation-" + id + ".xlsx", XLSX, reports.xlsx(id), user);
    }

    @GetMapping("/batches/{id}/export.csv")
    public ResponseEntity<byte[]> csv(@PathVariable UUID id, @CurrentUser String user) {
        if (!batches.existsById(id)) {
            throw new NotFoundException("Batch");
        }
        String header = "row,side,reference,amount,currency,date,counterparty,description,match_status\n";
        try (Stream<Transaction> rows = transactions.streamByBatchIdAndSystemToOrderByRowNumber(id, Transaction.CURRENT)) {
            String csv = rows.map(ExportController::line).collect(Collectors.joining("\n", header, "\n"));
            return download("ReconciliationBatch", id, "batch-" + id + ".csv", new MediaType("text", "csv", StandardCharsets.UTF_8),
                    csv.getBytes(StandardCharsets.UTF_8), user);
        }
    }

    private ResponseEntity<byte[]> download(String entityType, UUID id, String fileName, MediaType type, byte[] content,
                                            String user) {
        events.audit("REPORT_DOWNLOADED", EventPublisher.Action.FILE_DOWNLOAD, entityType, id, user, null,
                Map.of("fileName", fileName));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(fileName).build().toString())
                .contentType(type)
                .body(content);
    }

    private static String line(Transaction t) {
        return Stream.of(String.valueOf(t.getRowNumber()), t.getSide().name(), text(t.getTransactionRef()),
                        t.getAmount().toPlainString(), t.getCurrency(), t.getTransactionDate().toString(),
                        text(t.getCounterparty()), text(t.getDescription()), t.getMatchStatus().name())
                .collect(Collectors.joining(","));
    }

    /**
     * Quotes a text from an uploaded file. Excel would run a value like {@code =HYPERLINK(...)} as a
     * formula; the apostrophe makes it text.
     */
    static String text(String value) {
        if (value == null) {
            return "";
        }
        String safe = value.matches("(?s)^[=+\\-@\\t\\r].*") ? "'" + value : value;
        return safe.matches("(?s).*[\",\\n\\r].*") ? '"' + safe.replace("\"", "\"\"") + '"' : safe;
    }
}
