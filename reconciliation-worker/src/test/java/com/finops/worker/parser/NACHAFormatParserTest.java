package com.finops.worker.parser;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link NACHAFormatParser} — US ACH 94-char fixed-width format.
 */
@DisplayName("NACHAFormatParser — US ACH Parsing (94-char)")
class NACHAFormatParserTest {

    private NACHAFormatParser parser;
    private ReconciliationBatch batch;

    @BeforeEach
    void setUp() {
        parser = new NACHAFormatParser();
        batch = mock(ReconciliationBatch.class);
        when(batch.getId()).thenReturn(java.util.UUID.randomUUID());
    }

    @Test
    @DisplayName("supports('NACHA') and supports('ACH') = true")
    void testSupportsMethod() {
        assertThat(parser.supports("NACHA")).isTrue();
        assertThat(parser.supports("ACH")).isTrue();
        assertThat(parser.supports("CSV")).isFalse();
    }

    @Test
    @DisplayName("amountScaleFactor returns 100 (cents)")
    void testAmountScaleFactor() {
        assertThat(parser.amountScaleFactor()).isEqualTo(100);
    }

    @Test
    @DisplayName("CENTS TRAP: '0000050000' → $500.00 (÷100)")
    void testCentsTrap() {
        String nachaFile = buildNACHAFile("22", "0000050000");  // Credit, 50000 cents = $500.00
        List<Transaction> txns = parse(nachaFile);

        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getAmount()).isEqualByComparingTo("500.00");
    }

    @Test
    @DisplayName("Credit code 22 (checking credit) → positive amount")
    void testCreditCode() {
        String nachaFile = buildNACHAFile("22", "0000100000");  // $1000.00
        List<Transaction> txns = parse(nachaFile);

        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getAmount()).isPositive();
    }

    @Test
    @DisplayName("Debit code 27 (checking debit) → negative amount")
    void testDebitCode() {
        String nachaFile = buildNACHAFile("27", "0000100000");  // $1000.00
        List<Transaction> txns = parse(nachaFile);

        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getAmount()).isNegative();
        assertThat(txns.get(0).getAmount()).isEqualByComparingTo("-1000.00");
    }

    @Test
    @DisplayName("Currency defaults to USD")
    void testCurrencyUSD() {
        String nachaFile = buildNACHAFile("22", "0000050000");
        List<Transaction> txns = parse(nachaFile);

        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getCurrency()).isEqualTo("USD");
    }

    // ── Helper: Build a minimal valid NACHA file ────────────────────

    private String buildNACHAFile(String txCode, String amount) {
        // Record type 1: File Header (94 chars)
        // Pos 1='1', Pos 2-3='01' (priority)
        StringBuilder fileHeader = new StringBuilder("1");
        fileHeader.append("01");  // Priority code
        while (fileHeader.length() < 94) fileHeader.append(' ');

        // Record type 5: Batch Header (94 chars)
        // Pos 1='5', Company name at 5-20, Effective entry date at 70-75
        StringBuilder batchHeader = new StringBuilder("5");
        batchHeader.append("200");  // Service class code
        batchHeader.append(String.format("%-16s", "ACME PAYMENTS"));  // Company name (4-20)
        while (batchHeader.length() < 69) batchHeader.append(' ');
        batchHeader.append("250320");  // Effective date (69-75)
        while (batchHeader.length() < 94) batchHeader.append(' ');

        // Record type 6: Entry Detail (94 chars)
        // Pos 1='6', Pos 2-3=txCode, Pos 4-12=routing, Pos 13=checkDigit
        // Pos 14-30=account, Pos 31-40=amount, Pos 41-55=individualId
        // Pos 56-77=individualName, Pos 78-79=discretionary, Pos 80=addenda
        // Pos 81-94=traceNumber
        StringBuilder entry = new StringBuilder("6");
        entry.append(txCode);                                        // Tx code (2-3)
        entry.append("091000019");                                   // Routing (4-12)
        entry.append("9");                                           // Check digit (13)
        entry.append(String.format("%-17s", "12345678901"));         // Account (14-30)
        entry.append(amount);                                        // Amount (31-40)
        entry.append(String.format("%-15s", "EMP-001"));             // Individual ID (41-55)
        entry.append(String.format("%-22s", "John M Smith"));        // Name (56-77)
        entry.append("  ");                                          // Discretionary (78-79)
        entry.append("0");                                           // Addenda (80)
        entry.append(String.format("%-14s", "09100001900001"));     // Trace (81-94)

        // Record type 8: Batch Control (94 chars)
        StringBuilder batchControl = new StringBuilder("8");
        while (batchControl.length() < 94) batchControl.append('0');

        // Record type 9: File Control (94 chars)
        StringBuilder fileControl = new StringBuilder("9");
        while (fileControl.length() < 94) fileControl.append('0');

        return fileHeader + "\n" + batchHeader + "\n" + entry + "\n" +
                batchControl + "\n" + fileControl + "\n";
    }

    private List<Transaction> parse(String content) {
        InputStream is = new ByteArrayInputStream(content.getBytes(StandardCharsets.US_ASCII));
        return parser.parse(is, batch, 0);
    }
}
