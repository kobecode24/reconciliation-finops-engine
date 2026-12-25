package com.finops.worker.service;

import com.finops.worker.domain.entity.Account;
import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.enums.BatchStatus;
import com.finops.worker.domain.repository.AccountRepository;
import com.finops.worker.domain.repository.BatchRepository;
import com.finops.worker.matching.Side;
import com.finops.worker.parser.FormatDetector;
import com.finops.worker.parser.ParsedRow;
import com.finops.worker.parser.StatementFormatException;
import com.finops.worker.parser.StatementParser;
import com.finops.worker.parser.StatementSink;
import com.finops.worker.pdf.StatementDraft;
import com.finops.worker.service.BusinessMetrics.Result;
import com.finops.worker.service.StatementDraftService.Reviewed;
import com.finops.worker.storage.ObjectStorage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Reads an uploaded file into the database. */
@Slf4j
@Service
public class StatementImportService {

    private static final int CHUNK_SIZE = 5_000;

    private final BatchRepository batches;
    private final AccountRepository accounts;
    private final ObjectStorage storage;
    private final JdbcTemplate jdbc;
    private final JdbcClient jdbcClient;
    private final JsonMapper jsonMapper;
    private final EventPublisher events;
    private final Map<String, StatementParser> parsers;
    private final StatementDraftService drafts;
    private final BusinessMetrics metrics;

    public StatementImportService(BatchRepository batches, AccountRepository accounts, ObjectStorage storage,
                                  JdbcTemplate jdbc, JdbcClient jdbcClient, JsonMapper jsonMapper,
                                  EventPublisher events, List<StatementParser> parsers,
                                  StatementDraftService drafts, BusinessMetrics metrics) {
        this.batches = batches;
        this.accounts = accounts;
        this.storage = storage;
        this.jdbc = jdbc;
        this.jdbcClient = jdbcClient;
        this.jsonMapper = jsonMapper;
        this.events = events;
        this.drafts = drafts;
        this.metrics = metrics;
        this.parsers = parsers.stream().collect(Collectors.toMap(StatementParser::format, Function.identity()));
    }

    @Transactional
    public void markStarted(UUID batchId) {
        ReconciliationBatch batch = batch(batchId);
        if (batch.getStatus() == BatchStatus.PENDING) {
            batch.setStatus(BatchStatus.PROCESSING);
            batch.setStartedAt(Instant.now());
        }
    }

    /**
     * Imports the file in one transaction: after an error no part of it is left behind. A PDF that
     * cannot be read with certainty is not imported; the batch then waits for a person.
     *
     * @return the state of the batch afterwards
     * @throws StatementFormatException if the file cannot be read or its balances do not add up
     */
    @Transactional(rollbackFor = Exception.class)
    public BatchStatus importFile(UUID batchId) throws IOException {
        ReconciliationBatch batch = batch(batchId);
        if (batch.getStatus() != BatchStatus.PROCESSING) {
            return batch.getStatus(); // the attempt before was committed but not reported, or a person has not decided yet
        }
        Account account = batch.getAccountId() == null ? null : accounts.findById(batch.getAccountId())
                .orElseThrow(() -> new StatementFormatException("The account of this statement does not exist"));

        MessageDigest sha256 = sha256();
        Writer writer = new Writer(batch, account);
        try (InputStream stored = storage.open(batch.getFilePath())) {
            StoredFile file = new StoredFile(stored, sha256);
            BufferedInputStream input = new BufferedInputStream(file);
            input.mark(FormatDetector.HEADER_SIZE);
            byte[] header = input.readNBytes(FormatDetector.HEADER_SIZE);
            input.reset();
            String format = FormatDetector.detect(header, batch.getFileName());
            batch.setFileType(format);
            if (format.equals(FormatDetector.PDF)) {
                Optional<Reviewed> statement = statementOf(batch);
                if (statement.isEmpty()) {
                    return batch.getStatus();
                }
                write(statement.get(), writer);
            } else {
                try {
                    parsers.get(format).parse(input, writer);
                } catch (StatementFormatException e) {
                    file.failIfBroken();
                    throw e;
                }
            }
            file.transferTo(OutputStream.nullOutputStream()); // the hash covers the whole file
        }
        writer.finish();
        batch.setSha256(HexFormat.of().formatHex(sha256.digest()));
        refuseDuplicate(batch);

        batch.setTotalRecords(writer.count);
        batch.setStatus(BatchStatus.IMPORTED);
        batch.setCompletedAt(Instant.now());
        Map<String, Object> state = Map.of("status", BatchStatus.IMPORTED, "fileName", batch.getFileName(),
                "totalRecords", writer.count, "sha256", batch.getSha256());
        events.audit("BATCH_IMPORTED", EventPublisher.Action.STATUS_CHANGE, "ReconciliationBatch", batchId,
                EventPublisher.SYSTEM, null, state);
        events.notify("BATCH_IMPORTED", batchId, null, state);
        if (batch.isSynthetic()) {
            events.synthesisFeedback(batchId, state);
        }
        metrics.finished("import", Result.COMPLETED);
        metrics.imported(batch.getSide(), writer.count);
        log.info("Imported batch {}: {} rows, {}", batchId, writer.count, batch.getFileType());
        return batch.getStatus();
    }

    /**
     * The file as the storage delivers it. Several readers call it a wrong format when the connection breaks in the
     * middle, and a good file would be refused for ever. So this remembers it, and the import is tried again.
     */
    private static final class StoredFile extends DigestInputStream {

        private Exception failure;

        private StoredFile(InputStream stored, MessageDigest digest) {
            super(stored, digest);
        }

        @Override
        public int read() throws IOException {
            try {
                return super.read();
            } catch (IOException | RuntimeException e) {
                failure = e;
                throw e;
            }
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            try {
                return super.read(buffer, offset, length);
            } catch (IOException | RuntimeException e) {
                failure = e;
                throw e;
            }
        }

        private void failIfBroken() throws IOException {
            if (failure != null) {
                throw new IOException("The storage did not deliver the whole file", failure);
            }
        }

        @Override
        public void close() {
            // Some parsers close their input, but the rest of the file still has to be read
        }
    }

    /** What {@link StatementDraftService#prepare} read from the PDF, or empty if a person has to check it. */
    private Optional<Reviewed> statementOf(ReconciliationBatch batch) {
        Optional<Reviewed> reviewed = drafts.reviewed(batch.getId());
        if (reviewed.isPresent()) {
            return reviewed;
        }
        if (batch.getAccountId() == null) {
            throw new StatementFormatException("Choose an account for a PDF statement");
        }
        StatementDraft draft = drafts.draft(batch.getId());
        if (draft.isCertain()) {
            return Optional.of(Reviewed.of(draft));
        }
        batch.setStatus(BatchStatus.NEEDS_REVIEW);
        Map<String, Object> state = Map.of("status", batch.getStatus(), "fileName", batch.getFileName(),
                "rows", draft.rows().size(), "doubtfulRows", draft.rows().stream().filter(row -> row.doubt() != null).count());
        events.audit("STATEMENT_REVIEW_REQUESTED", EventPublisher.Action.STATUS_CHANGE, "ReconciliationBatch", batch.getId(),
                EventPublisher.SYSTEM, null, state);
        events.notify("BATCH_NEEDS_REVIEW", batch.getId(), batch.getUploadedBy(), state);
        return Optional.empty();
    }

    private static void write(Reviewed statement, StatementSink sink) {
        sink.opening(statement.openingBalance());
        int line = 0;
        for (Reviewed.Row row : statement.rows()) {
            line++;
            sink.row(new ParsedRow(line, null, null, row.amount(), null, row.date(), row.text(), row.text(),
                    Map.of("date", row.date().toString(), "text", row.text(), "amount", row.amount().toPlainString())));
        }
        sink.closing(statement.closingBalance());
    }

    /** @param refused the user has to repair the file */
    @Transactional
    public void markFailed(UUID batchId, String message, boolean refused) {
        ReconciliationBatch batch = batch(batchId);
        metrics.finished("import", refused ? Result.REFUSED : Result.ERROR);
        batch.setStatus(BatchStatus.FAILED);
        batch.setErrorMessage(message);
        batch.setCompletedAt(Instant.now());
        Map<String, Object> state = Map.of("status", BatchStatus.FAILED, "fileName", batch.getFileName(), "error", message);
        events.audit("BATCH_FAILED", EventPublisher.Action.STATUS_CHANGE, "ReconciliationBatch", batchId,
                EventPublisher.SYSTEM, null, state);
        events.notify("BATCH_FAILED", batchId, batch.getUploadedBy(), state);
        if (batch.isSynthetic()) {
            events.synthesisFeedback(batchId, state);
        }
    }

    private ReconciliationBatch batch(UUID batchId) {
        return batches.findById(batchId).orElseThrow(() -> new NotFoundException("Batch"));
    }

    private void refuseDuplicate(ReconciliationBatch batch) {
        if (batch.getAccountId() == null) {
            return; // reconciled with itself, so it cannot double anything
        }
        jdbcClient.sql("""
                        SELECT file_name FROM reconciliation_batches
                        WHERE account_id = :account AND side = :side AND sha256 = :sha AND status = 'IMPORTED' LIMIT 1""")
                .param("account", batch.getAccountId())
                .param("side", batch.getSide().name())
                .param("sha", batch.getSha256())
                .query(String.class).optional()
                .ifPresent(name -> {
                    throw new StatementFormatException("This file was already imported as '" + name + "'");
                });
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every JVM has it
        }
    }

    /** Numbers the rows, checks the balances and writes in chunks. */
    private final class Writer implements StatementSink {
        private final ReconciliationBatch batch;
        private final Account account;
        private final List<Object[]> chunk = new ArrayList<>(CHUNK_SIZE);
        private final Instant now = Instant.now();
        private int count;
        private BigDecimal total = BigDecimal.ZERO;
        private BigDecimal expected; // opening balance of the current statement plus its movements
        private BigDecimal fileOpening;
        private BigDecimal fileClosing;

        private Writer(ReconciliationBatch batch, Account account) {
            this.batch = batch;
            this.account = account;
        }

        @Override
        public void opening(BigDecimal balance) {
            expected = balance;
            if (fileOpening == null) {
                fileOpening = balance;
            }
        }

        @Override
        public void closing(BigDecimal balance) {
            if (expected != null) {
                check(expected, balance);
                expected = null;
            }
            fileClosing = balance;
        }

        @Override
        public void row(ParsedRow row) {
            count++;
            BigDecimal amount = row.amount().setScale(4, RoundingMode.HALF_EVEN);
            if (amount.precision() > 19) {
                throw new StatementFormatException(row.line(), "The amount is too large");
            }
            total = total.add(amount);
            if (expected != null) {
                expected = expected.add(amount);
            }
            // Derived from the position, so a repeated import writes the same ids
            UUID id = UUID.nameUUIDFromBytes((batch.getId() + "/" + count).getBytes(StandardCharsets.UTF_8));
            Timestamp timestamp = Timestamp.from(now);
            chunk.add(new Object[]{id, id, batch.getId(), count, side(row).name(), cut(row.sourceType(), 50),
                    cut(row.reference(), 255), amount, currency(row), row.date(), cut(row.counterparty(), 255),
                    row.description(), jsonMapper.writeValueAsString(row.raw()), batch.getUploadedBy(), timestamp,
                    Timestamp.from(row.date().atStartOfDay(ZoneOffset.UTC).toInstant()), timestamp});
            if (chunk.size() == CHUNK_SIZE) {
                flush();
            }
        }

        private void finish() {
            flush();
            if (count == 0 && fileOpening == null) {
                throw new StatementFormatException("The file contains no transactions");
            }
            // Balances typed in by the user, for formats that have none
            if (fileOpening == null && batch.getOpeningBalance() != null) {
                check(batch.getOpeningBalance().add(total), batch.getClosingBalance());
            } else {
                batch.setOpeningBalance(fileOpening);
                batch.setClosingBalance(fileClosing);
            }
        }

        private void check(BigDecimal calculated, BigDecimal closing) {
            if (calculated.compareTo(closing) != 0) {
                throw new StatementFormatException(("The balances do not add up: opening balance and movements give %s, "
                        + "but the closing balance is %s. Rows may be missing").formatted(
                        calculated.stripTrailingZeros().toPlainString(), closing.stripTrailingZeros().toPlainString()));
            }
        }

        private Side side(ParsedRow row) {
            if (batch.getSide() != null) {
                return batch.getSide();
            }
            if (row.sourceType() == null) {
                throw new StatementFormatException(row.line(), "The file does not say which side the row belongs to. "
                        + "Choose an account and a side, or add a column 'source_type' with BANK or ERP");
            }
            return row.sourceType().toUpperCase(Locale.ROOT).startsWith("BANK") ? Side.BANK : Side.ERP;
        }

        private String currency(ParsedRow row) {
            if (row.currency() != null) {
                return row.currency();
            }
            if (account == null) {
                throw new StatementFormatException(row.line(), "The currency is missing");
            }
            return account.getCurrency();
        }

        private static String cut(String text, int length) {
            return text == null || text.length() <= length ? text : text.substring(0, length);
        }

        private void flush() {
            jdbc.batchUpdate("""
                    INSERT INTO transactions (row_id, logical_transaction_id, batch_id, row_number, side, source_type,
                        transaction_ref, amount, currency, transaction_date, counterparty, description, raw_data,
                        uploaded_by, created_at, valid_from, system_from)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?)""", chunk);
            chunk.clear();
        }
    }
}
