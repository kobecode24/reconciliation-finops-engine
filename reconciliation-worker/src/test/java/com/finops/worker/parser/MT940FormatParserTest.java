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
 * Unit tests for {@link MT940FormatParser} — SWIFT FIN tag-based bank statement parser.
 */
@DisplayName("MT940FormatParser — SWIFT Bank Statement Parsing")
class MT940FormatParserTest {

    private MT940FormatParser parser;
    private ReconciliationBatch batch;

    @BeforeEach
    void setUp() {
        parser = new MT940FormatParser();
        batch = mock(ReconciliationBatch.class);
        when(batch.getId()).thenReturn(java.util.UUID.randomUUID());
    }

    @Test
    @DisplayName("supports('MT940') = true, supports('CSV') = false")
    void testSupportsMethod() {
        assertThat(parser.supports("MT940")).isTrue();
        assertThat(parser.supports("mt940")).isTrue();
        assertThat(parser.supports("CSV")).isFalse();
    }

    @Test
    @DisplayName("formatName returns 'SWIFT MT940'")
    void testFormatName() {
        assertThat(parser.formatName()).isEqualTo("SWIFT MT940");
    }

    @Test
    @DisplayName("decimalSeparator returns comma (MT940 convention)")
    void testDecimalSeparator() {
        assertThat(parser.decimalSeparator()).isEqualTo(',');
    }

    @Test
    @DisplayName("Parse credit transaction: D/C = C → positive amount")
    void testCreditTransaction() {
        String mt940 = """
                :20:TESTREF001
                :25:BANKUS33/123456789
                :28C:1/1
                :60F:C250319USD50000,00
                :61:250320C50000,00S103REF001
                :86:Credit payment from ACME Corp
                :62F:C250320USD100000,00
                """;

        List<Transaction> txns = parse(mt940);
        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getAmount()).isPositive();
        assertThat(txns.get(0).getAmount()).isEqualByComparingTo("50000.00");
    }

    @Test
    @DisplayName("Parse debit transaction: D/C = D → negative amount")
    void testDebitTransaction() {
        String mt940 = """
                :20:TESTREF002
                :25:BANKUS33/123456789
                :28C:1/1
                :60F:C250319USD50000,00
                :61:250320D12500,50S103REF002
                :86:Wire transfer to vendor
                :62F:C250320USD37499,50
                """;

        List<Transaction> txns = parse(mt940);
        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getAmount()).isNegative();
        assertThat(txns.get(0).getAmount()).isEqualByComparingTo("-12500.50");
    }

    @Test
    @DisplayName("Comma decimal separator: '750,00' → 750.00")
    void testCommaDecimalSeparator() {
        String mt940 = """
                :20:TESTREF003
                :25:BANKEU99/987654321
                :28C:1/1
                :60F:C250319EUR10000,00
                :61:250320C750,00S103REF003
                :86:Small credit
                :62F:C250320EUR10750,00
                """;

        List<Transaction> txns = parse(mt940);
        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getAmount()).isEqualByComparingTo("750.00");
    }

    @Test
    @DisplayName("Tag :86: with /NAME/ prefix extracts counterparty")
    void testTag86CounterpartyExtraction() {
        String mt940 = """
                :20:TESTREF004
                :25:BANKUS33/123456789
                :28C:1/1
                :60F:C250319USD50000,00
                :61:250320C1000,00S103REF004
                :86:/NAME/ACME Corp GmbH/REF/INV-2025-001
                :62F:C250320USD51000,00
                """;

        List<Transaction> txns = parse(mt940);
        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getCounterparty()).isEqualTo("ACME Corp GmbH");
    }

    @Test
    @DisplayName("Transaction reference extracted from :61: tag")
    void testTransactionRefExtraction() {
        String mt940 = """
                :20:STMT250320
                :25:BANKUS33/123456789
                :28C:1/1
                :60F:C250319USD50000,00
                :61:250320C2500,00S103MYREF123
                :86:Payment received
                :62F:C250320USD52500,00
                """;

        List<Transaction> txns = parse(mt940);
        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getTransactionRef()).isNotNull();
        assertThat(txns.get(0).getTransactionRef()).isNotEmpty();
    }

    @Test
    @DisplayName("Currency extracted from :60F: opening balance tag")
    void testCurrencyExtraction() {
        String mt940 = """
                :20:TESTREF005
                :25:BANKEU99/987654321
                :28C:1/1
                :60F:C250319EUR10000,00
                :61:250320C500,00S103REF005
                :86:EUR transaction
                :62F:C250320EUR10500,00
                """;

        List<Transaction> txns = parse(mt940);
        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getCurrency()).isEqualTo("EUR");
    }

    private List<Transaction> parse(String content) {
        InputStream is = new ByteArrayInputStream(content.getBytes(StandardCharsets.ISO_8859_1));
        return parser.parse(is, batch, 0);
    }
}
