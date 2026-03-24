package com.finops.worker.parser;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;

import java.io.InputStream;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * Format Parser SPI — pluggable parser for different bank statement formats.
 *
 * <p>Each implementation registers itself as a Spring bean and is auto-discovered
 * by {@code FileProcessingService} via constructor injection of {@code List<FormatParser>}.
 *
 * <p><strong>Supported formats:</strong>
 * <ul>
 *   <li>CSV — generic comma/semicolon/tab-separated (uniVocity parser)</li>
 *   <li>XLSX — Excel workbook (fastexcel-reader streaming)</li>
 *   <li>MT940 — SWIFT FIN tag-based bank statement</li>
 *   <li>BAI2 — US bank statement with hierarchical record codes</li>
 *   <li>CAMT.053 — ISO 20022 XML bank-to-customer account statement</li>
 * </ul>
 *
 * <p><strong>Amount Handling — The BigDecimal Cents Trap:</strong>
 * Banking formats represent amounts differently:
 * <ul>
 *   <li>ABA (Australia): unsigned integer in cents → divide by 100</li>
 *   <li>BAI2 (US): implied 2 decimal places → divide by 100</li>
 *   <li>MT940 (Global): comma decimal (6005012,88) → replace comma with period</li>
 *   <li>CSV/XLSX: locale-dependent → detect and parse</li>
 *   <li>CAMT.053 (XML): proper decimal in {@code <Amt>} → no scaling</li>
 * </ul>
 */
public interface FormatParser {

    /**
     * Parse the entire input stream into normalized Transaction entities.
     * Use this for small files or one-shot processing.
     *
     * @param input    the file input stream (do NOT close — caller manages lifecycle)
     * @param batch    the reconciliation batch for entity association
     * @param skipRows number of data rows to skip (checkpoint resumption)
     * @return list of parsed transactions
     */
    List<Transaction> parse(InputStream input, ReconciliationBatch batch, int skipRows);

    /**
     * Stream-based parsing for large files — flat-memory processing.
     * Buffers rows in chunks and flushes through the callback.
     *
     * @param input         the file input stream
     * @param batch         the reconciliation batch
     * @param skipRows      number of rows to skip (checkpoint)
     * @param chunkConsumer callback: (chunk of transactions, absolute offset)
     * @return total number of rows successfully parsed
     */
    int streamAndPersist(InputStream input, ReconciliationBatch batch, int skipRows,
                         BiConsumer<List<Transaction>, Integer> chunkConsumer);

    /**
     * Check if this parser supports the detected file format.
     *
     * @param fileType format identifier from {@code FormatDetector} (e.g. "MT940", "CSV", "BAI2")
     * @return true if this parser can handle the format
     */
    boolean supports(String fileType);

    /**
     * Human-readable format name for logging and audit.
     */
    String formatName();

    /**
     * Amount scale factor — handles the "BigDecimal Cents Trap".
     * Raw integer amounts are divided by this factor to get actual value.
     *
     * <p>Examples: 1 = no scaling (CSV, XLSX, CAMT.053),
     * 100 = cents (BAI2, ABA/Australia, CNAB/Brazil)
     *
     * @return scale factor (default: 1 = no scaling)
     */
    default int amountScaleFactor() {
        return 1;
    }

    /**
     * Decimal separator for this format.
     * '.' for CSV (US/UK), ',' for MT940/EU, '\0' for integer-only (BAI2/ABA).
     */
    default char decimalSeparator() {
        return '.';
    }
}
