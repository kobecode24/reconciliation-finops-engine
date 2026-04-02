package com.finops.worker.parser;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link XlsxFormatParser} — Excel XLSX ingestion format.
 *
 * <p><strong>Tier 3 Gap:</strong> This parser had ZERO tests despite being a
 * supported ingestion format. Tests cover:
 * <ul>
 *   <li>Core parsing: format detection, header extraction, field mapping</li>
 *   <li>BigDecimal precision: String-based construction, safe currency parsing</li>
 *   <li>Error handling: empty workbook, malformed rows, fatal lexical errors</li>
 *   <li>Streaming: chunk-based streamAndPersist with consumer callback</li>
 *   <li>Checkpoint resumption: skipRows parameter</li>
 * </ul>
 *
 * <p>Test workbooks are generated in-memory using fastexcel writer (org.dhatim:fastexcel)
 * — same project as the reader used by XlsxFormatParser.
 *
 * @see XlsxFormatParser
 * @see FormatParser
 */
@DisplayName("XlsxFormatParser — Excel XLSX Ingestion")
class XlsxFormatParserTest {

    private XlsxFormatParser parser;
    private ReconciliationBatch batch;

    @BeforeEach
    void setUp() {
        parser = new XlsxFormatParser();
        batch = mock(ReconciliationBatch.class);
        when(batch.getId()).thenReturn(UUID.randomUUID());
    }

    // ═══════════════════════════════════════════════════════════════════
    // Format Detection
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("supports('XLSX') = true, case-insensitive")
    void supportsMethod() {
        assertThat(parser.supports("XLSX")).isTrue();
        assertThat(parser.supports("xlsx")).isTrue();
        assertThat(parser.supports("Xlsx")).isTrue();
        assertThat(parser.supports("CSV")).isFalse();
        assertThat(parser.supports("MT940")).isFalse();
    }

    @Test
    @DisplayName("formatName() returns 'XLSX (Excel)'")
    void formatName() {
        assertThat(parser.formatName()).isEqualTo("XLSX (Excel)");
    }

    // ═══════════════════════════════════════════════════════════════════
    // Core Parsing
    // ═══════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("Core Parsing — Field Mapping")
    class CoreParsing {

        @Test
        @DisplayName("Parse standard 3-row XLSX → 3 transactions with correct field mapping")
        void parseStandardXlsx() throws Exception {
            byte[] xlsx = createStandardWorkbook(
                    new String[]{"source_type", "transaction_ref", "amount", "currency",
                            "transaction_date", "counterparty", "description"},
                    new Object[][]{
                            {"BANK", "REF-001", "1500.00", "USD", "2025-03-20", "Acme Corp", "Invoice payment"},
                            {"BANK", "REF-002", "250.50", "EUR", "2025-03-21", "Beta Ltd", "Consulting fee"},
                            {"INTERNAL", "REF-003", "99.99", "GBP", "2025-03-22", "Gamma Inc", "Subscription"}
                    }
            );

            List<Transaction> txns = parser.parse(new ByteArrayInputStream(xlsx), batch, 0);

            assertThat(txns).hasSize(3);

            // First transaction — verify all fields
            Transaction tx1 = txns.get(0);
            assertThat(tx1.getSourceType()).isEqualTo("BANK");
            assertThat(tx1.getTransactionRef()).isEqualTo("REF-001");
            assertThat(tx1.getAmount()).isEqualByComparingTo("1500.00");
            assertThat(tx1.getCurrency()).isEqualTo("USD");
            assertThat(tx1.getTransactionDate()).isEqualTo(LocalDate.of(2025, 3, 20));
            assertThat(tx1.getCounterparty()).isEqualTo("Acme Corp");
            assertThat(tx1.getDescription()).isEqualTo("Invoice payment");
            assertThat(tx1.getMatchStatus()).isEqualTo(MatchStatus.UNMATCHED);
            assertThat(tx1.getBatch()).isSameAs(batch);

            // Second transaction — EUR amount
            assertThat(txns.get(1).getAmount()).isEqualByComparingTo("250.50");
            assertThat(txns.get(1).getCurrency()).isEqualTo("EUR");

            // Third transaction — GBP
            assertThat(txns.get(2).getAmount()).isEqualByComparingTo("99.99");
        }

        @Test
        @DisplayName("Header auto-extraction preserves column names in rawData")
        void headerAutoExtraction() throws Exception {
            byte[] xlsx = createStandardWorkbook(
                    new String[]{"source_type", "transaction_ref", "amount", "currency",
                            "transaction_date", "counterparty", "description"},
                    new Object[][]{
                            {"BANK", "REF-001", "100.00", "USD", "2025-01-01", "Test", "Test desc"}
                    }
            );

            List<Transaction> txns = parser.parse(new ByteArrayInputStream(xlsx), batch, 0);

            assertThat(txns).hasSize(1);
            assertThat(txns.get(0).getRawData()).containsKey("source_type");
            assertThat(txns.get(0).getRawData()).containsKey("transaction_ref");
            assertThat(txns.get(0).getRawData()).containsKey("amount");
        }

        @Test
        @DisplayName("Missing optional fields (counterparty, description) → null defaults")
        void missingOptionalFields() throws Exception {
            byte[] xlsx = createStandardWorkbook(
                    new String[]{"source_type", "transaction_ref", "amount", "currency",
                            "transaction_date", "counterparty", "description"},
                    new Object[][]{
                            {"BANK", "REF-001", "100.00", "USD", "2025-01-01", "", ""}
                    }
            );

            List<Transaction> txns = parser.parse(new ByteArrayInputStream(xlsx), batch, 0);

            assertThat(txns).hasSize(1);
            assertThat(txns.get(0).getCounterparty()).isNull();
            assertThat(txns.get(0).getDescription()).isNull();
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // BigDecimal Precision
    // ═══════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("BigDecimal Precision — Financial Accuracy")
    class BigDecimalPrecision {

        @Test
        @DisplayName("Amount parsed via parseSafeCurrency preserves exact decimal value")
        void amountPrecision() throws Exception {
            byte[] xlsx = createStandardWorkbook(
                    new String[]{"source_type", "transaction_ref", "amount", "currency",
                            "transaction_date", "counterparty", "description"},
                    new Object[][]{
                            {"BANK", "REF-001", "0.10", "USD", "2025-01-01", "Test", "Test"}
                    }
            );

            List<Transaction> txns = parser.parse(new ByteArrayInputStream(xlsx), batch, 0);

            // parseSafeCurrency uses BigDecimal(String) — must be exact
            assertThat(txns.get(0).getAmount().compareTo(new BigDecimal("0.10"))).isEqualTo(0);
        }

        @Test
        @DisplayName("Currency symbol in amount cell is stripped correctly")
        void currencySymbolStripping() throws Exception {
            byte[] xlsx = createStandardWorkbook(
                    new String[]{"source_type", "transaction_ref", "amount", "currency",
                            "transaction_date", "counterparty", "description"},
                    new Object[][]{
                            {"BANK", "REF-001", "$1500.75", "USD", "2025-01-01", "Test", "Test"}
                    }
            );

            List<Transaction> txns = parser.parse(new ByteArrayInputStream(xlsx), batch, 0);

            assertThat(txns.get(0).getAmount()).isEqualByComparingTo("1500.75");
        }

        @Test
        @DisplayName("Negative amount (refund) parses correctly")
        void negativeAmount() throws Exception {
            byte[] xlsx = createStandardWorkbook(
                    new String[]{"source_type", "transaction_ref", "amount", "currency",
                            "transaction_date", "counterparty", "description"},
                    new Object[][]{
                            {"BANK", "REF-001", "-250.00", "USD", "2025-01-01", "Test", "Refund"}
                    }
            );

            List<Transaction> txns = parser.parse(new ByteArrayInputStream(xlsx), batch, 0);

            assertThat(txns.get(0).getAmount()).isNegative();
            assertThat(txns.get(0).getAmount()).isEqualByComparingTo("-250.00");
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // Error Handling
    // ═══════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("Error Handling — Edge Cases")
    class ErrorHandling {

        @Test
        @DisplayName("Empty workbook (no rows) → RuntimeException")
        void emptyWorkbook() throws Exception {
            byte[] xlsx = createEmptyWorkbook();

            assertThatThrownBy(() -> parser.parse(new ByteArrayInputStream(xlsx), batch, 0))
                    .isInstanceOf(RuntimeException.class)
                    .hasRootCauseMessage("XLSX file has no rows");
        }

        @Test
        @DisplayName("Malformed row (invalid date) → row skipped, valid rows parsed")
        void malformedRowSkipped() throws Exception {
            byte[] xlsx = createStandardWorkbook(
                    new String[]{"source_type", "transaction_ref", "amount", "currency",
                            "transaction_date", "counterparty", "description"},
                    new Object[][]{
                            {"BANK", "REF-001", "100.00", "USD", "2025-01-01", "Good", "Valid row"},
                            {"BANK", "REF-002", "200.00", "USD", "not-a-date", "Bad", "Invalid"},
                            {"BANK", "REF-003", "300.00", "USD", "2025-01-02", "Good", "Also valid"}
                    }
            );

            List<Transaction> txns = parser.parse(new ByteArrayInputStream(xlsx), batch, 0);

            // Row 2 skipped (DateTimeParseException), rows 1 and 3 parsed
            assertThat(txns).hasSize(2);
            assertThat(txns.get(0).getTransactionRef()).isEqualTo("REF-001");
            assertThat(txns.get(1).getTransactionRef()).isEqualTo("REF-003");
        }

        @Test
        @DisplayName("Fatal lexical error (invalid amount) → IllegalArgumentException")
        void fatalLexicalError() throws Exception {
            byte[] xlsx = createStandardWorkbook(
                    new String[]{"source_type", "transaction_ref", "amount", "currency",
                            "transaction_date", "counterparty", "description"},
                    new Object[][]{
                            {"BANK", "REF-001", "abc", "USD", "2025-01-01", "Test", "Invalid amount"}
                    }
            );

            assertThatThrownBy(() -> parser.parse(new ByteArrayInputStream(xlsx), batch, 0))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Invalid numeric payload");
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // Checkpoint Resumption
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("skipRows=2 → first 2 data rows skipped, only row 3 parsed")
    void checkpointResumption() throws Exception {
        byte[] xlsx = createStandardWorkbook(
                new String[]{"source_type", "transaction_ref", "amount", "currency",
                        "transaction_date", "counterparty", "description"},
                new Object[][]{
                        {"BANK", "REF-001", "100.00", "USD", "2025-01-01", "A", "First"},
                        {"BANK", "REF-002", "200.00", "USD", "2025-01-02", "B", "Second"},
                        {"BANK", "REF-003", "300.00", "USD", "2025-01-03", "C", "Third"}
                }
        );

        List<Transaction> txns = parser.parse(new ByteArrayInputStream(xlsx), batch, 2);

        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getTransactionRef()).isEqualTo("REF-003");
        assertThat(txns.get(0).getAmount()).isEqualByComparingTo("300.00");
    }

    // ═══════════════════════════════════════════════════════════════════
    // Streaming (streamAndPersist)
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("streamAndPersist delivers all rows through chunk consumer")
    void streamAndPersist() throws Exception {
        byte[] xlsx = createStandardWorkbook(
                new String[]{"source_type", "transaction_ref", "amount", "currency",
                        "transaction_date", "counterparty", "description"},
                createNRows(10)
        );

        List<List<Transaction>> chunks = new ArrayList<>();
        AtomicInteger lastOffset = new AtomicInteger(0);

        int totalParsed = parser.streamAndPersist(
                new ByteArrayInputStream(xlsx), batch, 0,
                (chunk, offset) -> {
                    chunks.add(new ArrayList<>(chunk));
                    lastOffset.set(offset);
                }
        );

        assertThat(totalParsed).isEqualTo(10);
        int totalTransactions = chunks.stream().mapToInt(List::size).sum();
        assertThat(totalTransactions).isEqualTo(10);
    }

    // ═══════════════════════════════════════════════════════════════════
    // Helpers — In-Memory XLSX Generation (fastexcel writer)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Creates an in-memory XLSX workbook with the given headers and data rows.
     */
    private byte[] createStandardWorkbook(String[] headers, Object[][] rows) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook wb = new Workbook(out, "TestApp", "1.0")) {
            Worksheet ws = wb.newWorksheet("Sheet1");

            // Write headers (row 0)
            for (int col = 0; col < headers.length; col++) {
                ws.value(0, col, headers[col]);
            }

            // Write data rows (row 1+)
            for (int row = 0; row < rows.length; row++) {
                for (int col = 0; col < rows[row].length; col++) {
                    Object val = rows[row][col];
                    if (val != null) {
                        ws.value(row + 1, col, val.toString());
                    }
                }
            }
        }
        return out.toByteArray();
    }

    /**
     * Creates an XLSX workbook with an empty sheet (no rows).
     */
    private byte[] createEmptyWorkbook() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook wb = new Workbook(out, "TestApp", "1.0")) {
            wb.newWorksheet("Sheet1");
            // No rows written — sheet is empty
        }
        return out.toByteArray();
    }

    /**
     * Generates N standard data rows for bulk/streaming tests.
     */
    private Object[][] createNRows(int n) {
        Object[][] rows = new Object[n][];
        for (int i = 0; i < n; i++) {
            rows[i] = new Object[]{
                    "BANK",
                    String.format("REF-%03d", i + 1),
                    String.format("%d.00", (i + 1) * 100),
                    "USD",
                    "2025-01-01",
                    "Vendor-" + (i + 1),
                    "Desc-" + (i + 1)
            };
        }
        return rows;
    }
}
