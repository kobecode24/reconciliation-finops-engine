package com.finops.worker.parser;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import com.univocity.parsers.csv.CsvParser;
import com.univocity.parsers.csv.CsvParserSettings;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;

/**
 * CSV parser using uniVocity-parsers for high-performance streaming.
 *
 * <p>Extracted from {@code FileProcessingService} — preserves all existing logic:
 * <ul>
 *   <li>Header auto-extraction</li>
 *   <li>Checkpoint resumption via skipRows</li>
 *   <li>Chunk-based streaming for flat-memory processing</li>
 *   <li>Per-row exception handling (skip malformed, continue stream)</li>
 *   <li>Fatal lexical validation errors abort entire batch</li>
 * </ul>
 *
 * <p><strong>Expected columns:</strong>
 * source_type, transaction_ref, amount, currency, transaction_date, counterparty, description
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CsvFormatParser implements FormatParser {

    private static final int STREAM_CHUNK_SIZE = 5_000;
    private final EncodingDetector encodingDetector;

    @Override
    public boolean supports(String fileType) {
        return "CSV".equalsIgnoreCase(fileType);
    }

    @Override
    public String formatName() {
        return "CSV (Generic)";
    }

    @Override
    public List<Transaction> parse(InputStream input, ReconciliationBatch batch, int skipRows) {
        List<Transaction> transactions = new ArrayList<>();

        CsvParserSettings settings = createSettings();
        CsvParser parser = new CsvParser(settings);

        // Phase 3: Auto-detect encoding instead of hardcoded UTF-8
        Charset charset = detectCharset(input);
        parser.beginParsing(new InputStreamReader(input, charset));

        String[] headers = parser.getContext().parsedHeaders();
        if (headers == null || headers.length == 0) {
            throw new RuntimeException("CSV file has no headers");
        }

        // Skip already-persisted rows (checkpoint resumption)
        for (int s = 0; s < skipRows; s++) {
            if (parser.parseNext() == null) {
                log.warn("CSV has fewer rows ({}) than skipRows ({})", s, skipRows);
                parser.stopParsing();
                return transactions;
            }
        }

        String[] row;
        int lineNumber = skipRows + 1;

        while ((row = parser.parseNext()) != null) {
            lineNumber++;
            try {
                Transaction tx = buildTransaction(headers, row, lineNumber, batch);
                transactions.add(tx);
            } catch (IllegalArgumentException e) {
                log.error("Fatal lexical validation error on line {}: {}", lineNumber, e.getMessage());
                parser.stopParsing();
                throw e;
            } catch (Exception e) {
                log.warn("Failed to parse CSV line {}: {}", lineNumber, e.getMessage());
            }
        }

        parser.stopParsing();
        log.info("Parsed {} transactions from CSV (skipped {} rows)", transactions.size(), skipRows);
        return transactions;
    }

    @Override
    public int streamAndPersist(InputStream input, ReconciliationBatch batch, int skipRows,
                                BiConsumer<List<Transaction>, Integer> chunkConsumer) {
        CsvParserSettings settings = createSettings();
        CsvParser parser = new CsvParser(settings);

        // Phase 3: Auto-detect encoding instead of hardcoded UTF-8
        Charset charset = detectCharset(input);
        parser.beginParsing(new InputStreamReader(input, charset));

        String[] headers = parser.getContext().parsedHeaders();
        if (headers == null || headers.length == 0) {
            throw new RuntimeException("CSV file has no headers");
        }

        for (int s = 0; s < skipRows; s++) {
            if (parser.parseNext() == null) {
                parser.stopParsing();
                return 0;
            }
        }

        List<Transaction> chunkBuffer = new ArrayList<>(STREAM_CHUNK_SIZE);
        AtomicInteger skippedRows = new AtomicInteger(0);
        int totalParsed = 0;
        int lineNumber = skipRows + 1;
        String[] row;

        while ((row = parser.parseNext()) != null) {
            lineNumber++;
            try {
                Transaction tx = buildTransaction(headers, row, lineNumber, batch);
                chunkBuffer.add(tx);
                totalParsed++;

                if (chunkBuffer.size() >= STREAM_CHUNK_SIZE) {
                    chunkConsumer.accept(chunkBuffer, skipRows + totalParsed);
                    chunkBuffer = new ArrayList<>(STREAM_CHUNK_SIZE);
                }
            } catch (IllegalArgumentException e) {
                log.error("Fatal lexical error on line {}: {}", lineNumber, e.getMessage());
                parser.stopParsing();
                throw e;
            } catch (Exception e) {
                log.warn("Skipping malformed row {}: {}", lineNumber, e.getMessage());
                skippedRows.incrementAndGet();
            }
        }

        if (!chunkBuffer.isEmpty()) {
            chunkConsumer.accept(chunkBuffer, skipRows + totalParsed);
        }

        parser.stopParsing();
        log.info("CSV streaming complete: {} rows parsed, {} skipped", totalParsed, skippedRows.get());
        return totalParsed;
    }

    // ── Private Helpers ──────────────────────────────────────────

    private CsvParserSettings createSettings() {
        CsvParserSettings settings = new CsvParserSettings();
        settings.setHeaderExtractionEnabled(true);
        settings.setLineSeparatorDetectionEnabled(true);
        settings.setMaxCharsPerColumn(65536);
        settings.trimValues(true);
        return settings;
    }

    private Transaction buildTransaction(String[] headers, String[] row, int lineNumber,
                                          ReconciliationBatch batch) {
        Map<String, Object> rawData = buildRawData(headers, row, lineNumber);

        return Transaction.builder()
                .batch(batch)
                .sourceType(getValueOrDefault(row, 0, "INTERNAL"))
                .transactionRef(getValueOrDefault(row, 1, "REF-" + lineNumber))
                .amount(parseSafeCurrency(getValueOrDefault(row, 2, "0")))
                .currency(getValueOrDefault(row, 3, "USD"))
                .transactionDate(LocalDate.parse(
                        getValueOrDefault(row, 4, LocalDate.now().toString()),
                        DateTimeFormatter.ISO_LOCAL_DATE))
                .counterparty(getValueOrNull(row, 5))
                .description(getValueOrNull(row, 6))
                .matchStatus(MatchStatus.UNMATCHED)
                .rawData(rawData)
                .build();
    }

    private Map<String, Object> buildRawData(String[] headers, String[] values, int lineNumber) {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("_line", lineNumber);
        for (int i = 0; i < Math.min(headers.length, values.length); i++) {
            String header = headers[i] != null ? headers[i].trim() : "col_" + i;
            String value = values[i] != null ? values[i].trim() : "";
            raw.put(header, value);
        }
        return raw;
    }

    private String getValueOrDefault(String[] values, int index, String defaultValue) {
        if (index < values.length && values[index] != null && !values[index].trim().isEmpty()) {
            return values[index].trim();
        }
        return defaultValue;
    }

    private String getValueOrNull(String[] values, int index) {
        if (index < values.length && values[index] != null && !values[index].trim().isEmpty()) {
            return values[index].trim();
        }
        return null;
    }

    private BigDecimal parseSafeCurrency(String value) {
        if (value == null || value.isBlank()) return BigDecimal.ZERO;
        String sanitized = value.replaceAll("[^\\d.-]", "");
        try {
            return new BigDecimal(sanitized);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "Lexical validation failed. Invalid numeric payload for amount: '" + value + "'");
        }
    }

    /**
     * Detect charset from the stream, wrapping in BufferedInputStream if needed.
     */
    private Charset detectCharset(InputStream input) {
        if (input instanceof BufferedInputStream bis) {
            return encodingDetector.detect(bis);
        }
        // If not already buffered, we can't mark/reset — fall back to UTF-8
        log.debug("InputStream not buffered, using UTF-8 default for CSV");
        return java.nio.charset.StandardCharsets.UTF_8;
    }
}
