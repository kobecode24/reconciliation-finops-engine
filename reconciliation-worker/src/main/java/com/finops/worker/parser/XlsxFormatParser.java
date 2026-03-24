package com.finops.worker.parser;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import lombok.extern.slf4j.Slf4j;
import org.dhatim.fastexcel.reader.Cell;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Row;
import org.dhatim.fastexcel.reader.Sheet;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

/**
 * XLSX parser using fastexcel-reader for streaming Excel processing.
 *
 * <p>Extracted from {@code FileProcessingService} — preserves all existing logic:
 * <ul>
 *   <li>fastexcel streaming (never loads full workbook into memory)</li>
 *   <li>Header extraction from first row</li>
 *   <li>Chunk-based streaming with configurable buffer size</li>
 *   <li>Per-row exception handling</li>
 * </ul>
 */
@Slf4j
@Component
public class XlsxFormatParser implements FormatParser {

    private static final int STREAM_CHUNK_SIZE = 5_000;

    @Override
    public boolean supports(String fileType) {
        return "XLSX".equalsIgnoreCase(fileType);
    }

    @Override
    public String formatName() {
        return "XLSX (Excel)";
    }

    @Override
    public List<Transaction> parse(InputStream input, ReconciliationBatch batch, int skipRows) {
        List<Transaction> collected = new ArrayList<>();
        streamAndPersist(input, batch, skipRows, (chunk, offset) -> collected.addAll(chunk));
        return collected;
    }

    @Override
    public int streamAndPersist(InputStream input, ReconciliationBatch batch, int skipRows,
                                BiConsumer<List<Transaction>, Integer> chunkConsumer) {
        try (ReadableWorkbook wb = new ReadableWorkbook(input)) {
            Sheet sheet = wb.getFirstSheet();

            // Build header map from first row
            String[] headers;
            try (Stream<Row> rowStream = sheet.openStream()) {
                Row headerRow = rowStream.findFirst()
                        .orElseThrow(() -> new RuntimeException("XLSX file has no rows"));
                headers = new String[headerRow.getCellCount()];
                for (int i = 0; i < headerRow.getCellCount(); i++) {
                    Cell cell = headerRow.getCell(i);
                    headers[i] = cell != null ? cell.asString().trim() : "col_" + i;
                }
            }

            if (headers.length == 0) {
                throw new RuntimeException("XLSX file has no headers");
            }

            List<Transaction> chunkBuffer = new ArrayList<>(STREAM_CHUNK_SIZE);
            AtomicInteger skippedRows = new AtomicInteger(0);
            int totalParsed = 0;

            try (Stream<Row> dataStream = sheet.openStream()) {
                Iterator<Row> it = dataStream.skip(1 + skipRows).iterator();

                while (it.hasNext()) {
                    Row row = it.next();
                    int lineNumber = row.getRowNum();
                    try {
                        String[] values = new String[headers.length];
                        for (int i = 0; i < headers.length; i++) {
                            Cell cell = i < row.getCellCount() ? row.getCell(i) : null;
                            values[i] = cell != null ? cell.asString() : null;
                        }

                        Transaction tx = buildTransaction(headers, values, lineNumber, batch);
                        chunkBuffer.add(tx);
                        totalParsed++;

                        if (chunkBuffer.size() >= STREAM_CHUNK_SIZE) {
                            chunkConsumer.accept(chunkBuffer, skipRows + totalParsed);
                            chunkBuffer = new ArrayList<>(STREAM_CHUNK_SIZE);
                        }
                    } catch (IllegalArgumentException e) {
                        log.error("Fatal lexical error on XLSX row {}: {}", lineNumber, e.getMessage());
                        throw e;
                    } catch (Exception e) {
                        log.warn("Skipping malformed XLSX row {}: {}", lineNumber, e.getMessage());
                        skippedRows.incrementAndGet();
                    }
                }
            }

            if (!chunkBuffer.isEmpty()) {
                chunkConsumer.accept(chunkBuffer, skipRows + totalParsed);
            }

            log.info("XLSX streaming complete: {} rows parsed, {} skipped", totalParsed, skippedRows.get());
            return totalParsed;

        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to stream XLSX for batch {}", batch.getId(), e);
            throw new RuntimeException("XLSX streaming failed for batch " + batch.getId(), e);
        }
    }

    // ── Private Helpers (same as CsvFormatParser) ────────────────

    private Transaction buildTransaction(String[] headers, String[] row, int lineNumber,
                                          ReconciliationBatch batch) {
        Map<String, Object> rawData = new LinkedHashMap<>();
        rawData.put("_line", lineNumber);
        for (int i = 0; i < Math.min(headers.length, row.length); i++) {
            rawData.put(headers[i] != null ? headers[i].trim() : "col_" + i,
                    row[i] != null ? row[i].trim() : "");
        }

        return Transaction.builder()
                .batch(batch)
                .sourceType(getVal(row, 0, "INTERNAL"))
                .transactionRef(getVal(row, 1, "REF-" + lineNumber))
                .amount(parseSafeCurrency(getVal(row, 2, "0")))
                .currency(getVal(row, 3, "USD"))
                .transactionDate(LocalDate.parse(
                        getVal(row, 4, LocalDate.now().toString()),
                        DateTimeFormatter.ISO_LOCAL_DATE))
                .counterparty(getValOrNull(row, 5))
                .description(getValOrNull(row, 6))
                .matchStatus(MatchStatus.UNMATCHED)
                .rawData(rawData)
                .build();
    }

    private String getVal(String[] v, int i, String def) {
        return i < v.length && v[i] != null && !v[i].trim().isEmpty() ? v[i].trim() : def;
    }

    private String getValOrNull(String[] v, int i) {
        return i < v.length && v[i] != null && !v[i].trim().isEmpty() ? v[i].trim() : null;
    }

    private BigDecimal parseSafeCurrency(String value) {
        if (value == null || value.isBlank()) return BigDecimal.ZERO;
        String sanitized = value.replaceAll("[^\\d.-]", "");
        try {
            return new BigDecimal(sanitized);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid numeric payload: '" + value + "'");
        }
    }
}
