package com.finops.worker.parser;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link CFONB120FormatParser} — French banking 120-char format
 * with EBCDIC zoned decimal sign encoding.
 */
@DisplayName("CFONB120FormatParser — French Banking (120-char, Zoned Decimal)")
class CFONB120FormatParserTest {

    private CFONB120FormatParser parser;
    private ReconciliationBatch batch;

    @BeforeEach
    void setUp() {
        parser = new CFONB120FormatParser();
        batch = mock(ReconciliationBatch.class);
        when(batch.getId()).thenReturn(java.util.UUID.randomUUID());
    }

    @Test
    @DisplayName("supports('CFONB120') and supports('CFONB') = true")
    void testSupportsMethod() {
        assertThat(parser.supports("CFONB120")).isTrue();
        assertThat(parser.supports("CFONB")).isTrue();
        assertThat(parser.supports("CSV")).isFalse();
    }

    @Test
    @DisplayName("amountScaleFactor returns 100 (centimes)")
    void testAmountScaleFactor() {
        assertThat(parser.amountScaleFactor()).isEqualTo(100);
    }

    @Test
    @DisplayName("EBCDIC zoned decimal: last char 'A' → +1 (positive)")
    void testZonedDecimalPositive() {
        // Record type 04 (movement), amount field ends with 'A' = digit 1, positive
        // Amount position 91-104 (14 chars): "0000000050000A" = 500001 centimes ÷ 100 = 5000.01
        String cfonb = buildCFONBFile("0000000050000A");
        List<Transaction> txns = parse(cfonb);

        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getAmount()).isPositive();
    }

    @Test
    @DisplayName("EBCDIC zoned decimal: last char 'J' → -1 (negative)")
    void testZonedDecimalNegative() {
        // Amount ending with 'J' = digit 1, negative
        // "0000000050000J" = -(500001) centimes ÷ 100 = -5000.01
        String cfonb = buildCFONBFile("0000000050000J");
        List<Transaction> txns = parse(cfonb);

        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getAmount()).isNegative();
    }

    @Test
    @DisplayName("Currency defaults to EUR")
    void testCurrencyEUR() {
        String cfonb = buildCFONBFile("0000000010000A");
        List<Transaction> txns = parse(cfonb);

        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getCurrency()).isEqualTo("EUR");
    }

    // ── Helper: Build a minimal valid CFONB 120 file ────────────────

    private String buildCFONBFile(String amountField) {
        Charset charset = Charset.forName("ISO-8859-1");

        // Record type 01: Old Balance (120 chars)
        StringBuilder oldBalance = new StringBuilder("01");
        while (oldBalance.length() < 120) oldBalance.append('0');

        // Record type 04: Movement/Transaction (120 chars)
        // Positions: 1-2=code(04), 3-6=bankCode, 7-11=internalOp, 12-18=opDate(ddMMyy)
        // 19-20=rejectCode, 21-24=branchCode, 25-35=accountNo, 36-37=opCode
        // 38-40=valueDay, 41-48=reference, 49-79=label, 80-90=valueDateMMYY+extra
        // 91-104=amount(14 chars), 105-120=free
        StringBuilder movement = new StringBuilder("04");
        movement.append("1234");              // Bank code (3-6)
        movement.append("00000");             // Internal op (7-11)
        movement.append("200325");            // Operation date ddMMyy (12-17) = 20 Mar 25
        movement.append("  ");                // Reject code fill (18-20)... adjust
        // Pad to position 40 for reference
        while (movement.length() < 40) movement.append(' ');
        movement.append("REF-FR01");          // Reference (41-48)
        movement.append(String.format("%-31s", "Virement SEPA"));  // Label (49-79)
        // Pad to position 90 for amount field
        while (movement.length() < 90) movement.append(' ');
        movement.append(String.format("%-14s", amountField));  // Amount (91-104)
        // Pad to 120
        while (movement.length() < 120) movement.append(' ');

        // Record type 07: New Balance (120 chars)
        StringBuilder newBalance = new StringBuilder("07");
        while (newBalance.length() < 120) newBalance.append('0');

        return oldBalance.toString() + "\n" + movement.toString() + "\n" + newBalance.toString() + "\n";
    }

    private List<Transaction> parse(String content) {
        InputStream is = new ByteArrayInputStream(content.getBytes(Charset.forName("ISO-8859-1")));
        return parser.parse(is, batch, 0);
    }
}
