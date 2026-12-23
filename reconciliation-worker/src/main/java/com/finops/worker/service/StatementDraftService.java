package com.finops.worker.service;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.enums.BatchStatus;
import com.finops.worker.domain.repository.BatchRepository;
import com.finops.worker.pdf.PdfStatementReader;
import com.finops.worker.pdf.StatementDraft;
import com.finops.worker.service.EventPublisher.Action;
import com.finops.worker.storage.ObjectStorage;
import com.finops.worker.workflow.WorkflowStarter;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

/** Statements in PDF files that could not be read with certainty, and what a person made of them. */
@Service
@RequiredArgsConstructor
@Transactional
public class StatementDraftService {

    /** What the import uses. */
    public record Reviewed(BigDecimal openingBalance, BigDecimal closingBalance, List<Row> rows) {
        public record Row(LocalDate date, String text, BigDecimal amount) {
        }

        static Reviewed of(StatementDraft draft) {
            return new Reviewed(draft.openingBalance(), draft.closingBalance(), draft.rows().stream()
                    .map(row -> new Row(row.date(), row.text(), row.amount())).toList());
        }
    }

    private static final String PDF_MARK = "%PDF";

    private final BatchRepository batches;
    private final ObjectStorage storage;
    private final PdfStatementReader reader;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final EventPublisher events;
    private final WorkflowStarter workflows;

    @Transactional(readOnly = true)
    public StatementDraft draft(UUID batchId) {
        return find(batchId).orElseThrow(() -> new NotFoundException("Draft"));
    }

    private Optional<StatementDraft> find(UUID batchId) {
        return jdbc.sql("SELECT draft::text FROM statement_drafts WHERE batch_id = :batch").param("batch", batchId)
                .query(String.class).optional().map(text -> json.readValue(text, StatementDraft.class));
    }

    Optional<Reviewed> reviewed(UUID batchId) {
        return jdbc.sql("SELECT reviewed::text FROM statement_drafts WHERE batch_id = :batch AND reviewed IS NOT NULL")
                .param("batch", batchId).query(String.class).optional().map(text -> json.readValue(text, Reviewed.class));
    }

    /**
     * Reads the file if it is a PDF and was not read before. Recognizing a long scan takes minutes, so
     * this happens outside of the transaction of the import.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void prepare(UUID batchId) throws IOException {
        if (find(batchId).isPresent()) {
            return; // the attempt before got this far
        }
        byte[] pdf;
        try (BufferedInputStream file = new BufferedInputStream(storage.open(batch(batchId).getFilePath()))) {
            file.mark(PDF_MARK.length());
            String start = new String(file.readNBytes(PDF_MARK.length()), StandardCharsets.ISO_8859_1);
            if (!start.equals(PDF_MARK)) {
                return;
            }
            file.reset();
            pdf = file.readAllBytes();
        }
        StatementDraft draft = reader.read(pdf);
        jdbc.sql("INSERT INTO statement_drafts (batch_id, draft) VALUES (:batch, :draft::jsonb) ON CONFLICT DO NOTHING")
                .param("batch", batchId).param("draft", json.writeValueAsString(draft)).update();
    }

    public byte[] picture(UUID batchId, int page) throws IOException {
        ReconciliationBatch batch = batch(batchId);
        draft(batchId); // only files that were read as a PDF
        try (InputStream file = storage.open(batch.getFilePath())) {
            return reader.picture(file.readAllBytes(), page);
        }
    }

    /**
     * Imports the statement with these rows.
     *
     * @throws IllegalArgumentException if the balances do not add up: then something is still wrong
     */
    public void confirm(UUID batchId, Reviewed reviewed, String user) {
        ReconciliationBatch batch = waiting(batchId);
        BigDecimal calculated = reviewed.rows().stream().map(Reviewed.Row::amount)
                .reduce(reviewed.openingBalance(), BigDecimal::add);
        if (calculated.compareTo(reviewed.closingBalance()) != 0) {
            throw new IllegalArgumentException("Opening balance and movements give %s, but the closing balance is %s"
                    .formatted(calculated.toPlainString(), reviewed.closingBalance().toPlainString()));
        }
        Reviewed before = Reviewed.of(draft(batchId));
        jdbc.sql("UPDATE statement_drafts SET reviewed = :reviewed::jsonb, reviewed_by = :user, reviewed_at = now() WHERE batch_id = :batch")
                .param("reviewed", json.writeValueAsString(reviewed)).param("user", user).param("batch", batchId).update();
        batch.setStatus(BatchStatus.PENDING);
        events.audit("STATEMENT_REVIEWED", Action.MANUAL_OVERRIDE, "ReconciliationBatch", batchId, user,
                differences(before, reviewed), differences(reviewed, before));
        workflows.statementReviewed(batchId);
    }

    public void discard(UUID batchId, String user) {
        ReconciliationBatch batch = waiting(batchId);
        batch.setStatus(BatchStatus.FAILED);
        batch.setErrorMessage("Discarded after the review");
        events.audit("STATEMENT_DISCARDED", Action.REJECT, "ReconciliationBatch", batchId, user,
                Map.of("status", BatchStatus.NEEDS_REVIEW), Map.of("status", BatchStatus.FAILED));
        workflows.statementReviewed(batchId);
    }

    /** Only what the person changed, so that an auditor finds it. */
    private static Map<String, Object> differences(Reviewed statement, Reviewed other) {
        return Map.of(
                "openingBalance", String.valueOf(statement.openingBalance()),
                "closingBalance", String.valueOf(statement.closingBalance()),
                "rows", statement.rows().size(),
                "changedRows", IntStream.range(0, statement.rows().size())
                        .filter(i -> i >= other.rows().size() || !statement.rows().get(i).equals(other.rows().get(i)))
                        .mapToObj(i -> "%d: %s".formatted(i + 1, statement.rows().get(i))).limit(200).toList());
    }

    private ReconciliationBatch waiting(UUID batchId) {
        ReconciliationBatch batch = batch(batchId);
        if (batch.getStatus() != BatchStatus.NEEDS_REVIEW) {
            throw new ConflictException("This file does not wait for a review");
        }
        return batch;
    }

    private ReconciliationBatch batch(UUID batchId) {
        return batches.findById(batchId).orElseThrow(() -> new NotFoundException("Batch"));
    }
}
