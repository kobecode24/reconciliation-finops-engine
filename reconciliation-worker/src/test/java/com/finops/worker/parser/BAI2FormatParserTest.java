package com.finops.worker.parser;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link BAI2FormatParser} — US banking format with cents trap.
 */
@DisplayName("BAI2FormatParser — US Banking Statement Parsing")
class BAI2FormatParserTest {

    private BAI2FormatParser parser;
    private ReconciliationBatch batch;

    @BeforeEach
    void setUp() {
        parser = new BAI2FormatParser();
        batch = mock(ReconciliationBatch.class);
        when(batch.getId()).thenReturn(java.util.UUID.randomUUID());
    }

    @Test
    @DisplayName("supports('BAI2') = true, supports('MT940') = false")
    void testSupportsMethod() {
        assertThat(parser.supports("BAI2")).isTrue();
        assertThat(parser.supports("bai2")).isTrue();
        assertThat(parser.supports("MT940")).isFalse();
    }

    @Test
    @DisplayName("amountScaleFactor returns 100 (cents)")
    void testAmountScaleFactor() {
        assertThat(parser.amountScaleFactor()).isEqualTo(100);
    }

    @Test
    @DisplayName("CENTS TRAP: '5000000' → $50,000.00 (÷100), NOT $5,000,000")
    void testCentsTrap() {
        // Record 16 with type code 191 (incoming wire), amount = 5000000 cents = $50,000.00
        String bai2 = """
                01,ORIGBANK,DESTBANK,250320,1200,1,80/
                02,DESTBANK,ORIGBANK,1,250320,USD,2/
                03,123456789,USD,010,5000000,,,/
                16,191,5000000,,BANKREF001,CUSTREF001,Wire payment/
                49,5000000,1/
                98,5000000,1,1/
                99,5000000,1,1,1/
                """;

        List<Transaction> txns = parse(bai2);
        assertThat(txns).hasSize(1);
        // 5000000 cents ÷ 100 = $50,000.00
        assertThat(txns.get(0).getAmount()).isEqualByComparingTo("50000.00");
    }

    @Test
    @DisplayName("Credit type code 191 (incoming wire) → positive amount")
    void testCreditTypeCode() {
        String bai2 = """
                01,ORIGBANK,DESTBANK,250320,1200,1,80/
                02,DESTBANK,ORIGBANK,1,250320,USD,2/
                03,123456789,USD,010,100000,,,/
                16,191,100000,,BANKREF,CUSTREF,Incoming wire/
                49,100000,1/
                98,100000,1,1/
                99,100000,1,1,1/
                """;

        List<Transaction> txns = parse(bai2);
        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getAmount()).isPositive();
        assertThat(txns.get(0).getSourceType()).isEqualTo("INCOMING_WIRE");
    }

    @Test
    @DisplayName("Debit type code 451 (outgoing wire) → negative amount")
    void testDebitTypeCode() {
        String bai2 = """
                01,ORIGBANK,DESTBANK,250320,1200,1,80/
                02,DESTBANK,ORIGBANK,1,250320,USD,2/
                03,123456789,USD,010,100000,,,/
                16,451,250000,,BANKREF,CUSTREF,Outgoing wire/
                49,250000,1/
                98,250000,1,1/
                99,250000,1,1,1/
                """;

        List<Transaction> txns = parse(bai2);
        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getAmount()).isNegative();
        assertThat(txns.get(0).getAmount()).isEqualByComparingTo("-2500.00");
        assertThat(txns.get(0).getSourceType()).isEqualTo("OUTGOING_WIRE");
    }

    @Test
    @DisplayName("Record 88 continuation appends to previous transaction description")
    void testRecord88Continuation() {
        String bai2 = """
                01,ORIGBANK,DESTBANK,250320,1200,1,80/
                02,DESTBANK,ORIGBANK,1,250320,USD,2/
                03,123456789,USD,010,100000,,,/
                16,191,100000,,BANKREF,CUSTREF,Initial text/
                88,Additional continuation text/
                49,100000,1/
                98,100000,1,1/
                99,100000,1,1,1/
                """;

        List<Transaction> txns = parse(bai2);
        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getDescription()).contains("Additional continuation text");
    }

    private List<Transaction> parse(String content) {
        InputStream is = new ByteArrayInputStream(content.getBytes(StandardCharsets.US_ASCII));
        return parser.parse(is, batch, 0);
    }
}
