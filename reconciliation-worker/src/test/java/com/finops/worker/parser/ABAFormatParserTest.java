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
 * Unit tests for {@link ABAFormatParser} — Australian 120-char fixed-width format.
 */
@DisplayName("ABAFormatParser — Australian Banking (120-char)")
class ABAFormatParserTest {

    private ABAFormatParser parser;
    private ReconciliationBatch batch;

    @BeforeEach
    void setUp() {
        parser = new ABAFormatParser();
        batch = mock(ReconciliationBatch.class);
        when(batch.getId()).thenReturn(java.util.UUID.randomUUID());
    }

    @Test
    @DisplayName("supports('ABA') = true")
    void testSupportsMethod() {
        assertThat(parser.supports("ABA")).isTrue();
        assertThat(parser.supports("aba")).isTrue();
        assertThat(parser.supports("CSV")).isFalse();
    }

    @Test
    @DisplayName("amountScaleFactor returns 100 (cents)")
    void testAmountScaleFactor() {
        assertThat(parser.amountScaleFactor()).isEqualTo(100);
    }

    @Test
    @DisplayName("CENTS TRAP: '000000050000' → AUD$500.00 (÷100)")
    void testCentsTrap() {
        String abaFile = buildABAFile("13", "0000050000");  // Credit, 50000 cents = $500.00
        List<Transaction> txns = parse(abaFile);

        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getAmount()).isEqualByComparingTo("500.00");
    }

    @Test
    @DisplayName("Credit transaction code 13 → positive amount")
    void testCreditTransactionCode() {
        String abaFile = buildABAFile("13", "0000100000");  // Credit, $1000.00
        List<Transaction> txns = parse(abaFile);

        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getAmount()).isPositive();
    }

    @Test
    @DisplayName("Debit transaction code 50 → negative amount")
    void testDebitTransactionCode() {
        String abaFile = buildABAFile("50", "0000100000");  // Debit, $1000.00
        List<Transaction> txns = parse(abaFile);

        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getAmount()).isNegative();
        assertThat(txns.get(0).getAmount()).isEqualByComparingTo("-1000.00");
    }

    @Test
    @DisplayName("Currency defaults to AUD")
    void testCurrencyAUD() {
        String abaFile = buildABAFile("13", "0000050000");
        List<Transaction> txns = parse(abaFile);

        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getCurrency()).isEqualTo("AUD");
    }

    // ── Helper: Build a minimal valid ABA file ──────────────────────

    private String buildABAFile(String txCode, String amountCents) {
        // Record type 0: Descriptive Record (120 chars)
        // Positions: 1=type, 2-8=BSB, ... 75-80=date
        StringBuilder header = new StringBuilder("0");
        header.append("       ");  // BSB (blank for header)
        while (header.length() < 74) header.append(' ');
        header.append("200325");  // Date: 20 Mar 2025
        while (header.length() < 120) header.append(' ');

        // Record type 1: Detail Record (120 chars)
        // 1=type, 2-8=BSB(063-879), 9-17=account, 18=indicator, 19-20=txCode
        // 21-30=amount(10 digits), 31-62=title, 63-80=reference, 81-87=traceBSB
        // 88-96=traceAccount, 97-112=remitter, 113-120=withholding
        StringBuilder detail = new StringBuilder("1");
        detail.append("063-879");                   // BSB (2-8)
        detail.append("123456789");                 // Account (9-17)
        detail.append(" ");                         // Indicator (18)
        detail.append(txCode);                      // Transaction code (19-20)
        detail.append(String.format("%10s", amountCents).replace(' ', '0'));  // Amount (21-30)
        detail.append(String.format("%-32s", "John Smith"));     // Title (31-62)
        detail.append(String.format("%-18s", "REF-ABA-001"));   // Reference (63-80)
        detail.append("063-879");                   // Trace BSB (81-87)
        detail.append("987654321");                 // Trace account (88-96)
        detail.append(String.format("%-16s", "ACME Payments"));  // Remitter (97-112)
        detail.append("00000000");                  // Withholding (113-120)

        // Record type 7: File Total (120 chars)
        StringBuilder total = new StringBuilder("7");
        while (total.length() < 120) total.append('0');

        return header + "\n" + detail + "\n" + total + "\n";
    }

    private List<Transaction> parse(String content) {
        InputStream is = new ByteArrayInputStream(content.getBytes(StandardCharsets.US_ASCII));
        return parser.parse(is, batch, 0);
    }
}
