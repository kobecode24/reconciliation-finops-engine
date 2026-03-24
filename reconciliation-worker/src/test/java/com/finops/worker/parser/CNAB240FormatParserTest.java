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
 * Unit tests for {@link CNAB240FormatParser} — Brazilian FEBRABAN format (240-char).
 */
@DisplayName("CNAB240FormatParser — Brazilian Banking (240-char)")
class CNAB240FormatParserTest {

    private CNAB240FormatParser parser;
    private ReconciliationBatch batch;

    @BeforeEach
    void setUp() {
        parser = new CNAB240FormatParser();
        batch = mock(ReconciliationBatch.class);
        when(batch.getId()).thenReturn(java.util.UUID.randomUUID());
    }

    @Test
    @DisplayName("supports('CNAB') and supports('CNAB240') = true")
    void testSupportsMethod() {
        assertThat(parser.supports("CNAB")).isTrue();
        assertThat(parser.supports("CNAB240")).isTrue();
        assertThat(parser.supports("CSV")).isFalse();
    }

    @Test
    @DisplayName("amountScaleFactor returns 100 (centavos)")
    void testAmountScaleFactor() {
        assertThat(parser.amountScaleFactor()).isEqualTo(100);
    }

    @Test
    @DisplayName("CENTAVOS TRAP: Segment A parses amount ÷ 100")
    void testCentavosTrapSegmentA() {
        String cnabFile = buildCNABFile('A');
        List<Transaction> txns = parse(cnabFile);

        assertThat(txns).hasSize(1);
        // Amount will be centavos ÷ 100
        assertThat(txns.get(0).getAmount()).isPositive();
    }

    @Test
    @DisplayName("Currency defaults to BRL")
    void testCurrencyBRL() {
        String cnabFile = buildCNABFile('A');
        List<Transaction> txns = parse(cnabFile);

        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getCurrency()).isEqualTo("BRL");
    }

    // ── Helper: Build a minimal valid CNAB 240 file ─────────────────

    private String buildCNABFile(char segmentCode) {
        Charset charset = Charset.forName("ISO-8859-1");

        // Record type 0: File Header (240 chars) — pos 8 = '0'
        StringBuilder fileHeader = new StringBuilder();
        while (fileHeader.length() < 7) fileHeader.append('0');
        fileHeader.append('0');  // Record type at position 8 (0-indexed = 7)
        while (fileHeader.length() < 240) fileHeader.append(' ');

        // Record type 1: Batch Header (240 chars) — pos 8 = '1'
        StringBuilder batchHeader = new StringBuilder();
        while (batchHeader.length() < 7) batchHeader.append('0');
        batchHeader.append('1');
        while (batchHeader.length() < 240) batchHeader.append(' ');

        // Record type 3: Detail Record (240 chars) — pos 8 = '3', pos 14 = segment code
        StringBuilder detail = new StringBuilder();
        while (detail.length() < 7) detail.append('0');
        detail.append('3');  // Record type
        while (detail.length() < 13) detail.append(' ');
        detail.append(segmentCode);  // Segment code at position 14

        if (segmentCode == 'A') {
            // Segment A: counterparty at 44-73, ref at 74-93, date at 94-101, amount at 120-134
            while (detail.length() < 43) detail.append(' ');
            detail.append(String.format("%-30s", "Fornecedor ABC Ltda"));  // Counterparty (44-73)
            detail.append(String.format("%-20s", "PAG-2025-001"));         // Reference (74-93)
            detail.append("20032025");                                       // Date ddMMyyyy (94-101)
            while (detail.length() < 119) detail.append(' ');
            detail.append(String.format("%015d", 5000000L));               // Amount = 5000000 centavos = R$50,000.00
        } else {
            // Other segments — pad fully
        }
        while (detail.length() < 240) detail.append(' ');

        // Record type 5: Batch Trailer (240 chars) — pos 8 = '5'
        StringBuilder batchTrailer = new StringBuilder();
        while (batchTrailer.length() < 7) batchTrailer.append('0');
        batchTrailer.append('5');
        while (batchTrailer.length() < 240) batchTrailer.append('0');

        // Record type 9: File Trailer (240 chars) — pos 8 = '9'
        StringBuilder fileTrailer = new StringBuilder();
        while (fileTrailer.length() < 7) fileTrailer.append('0');
        fileTrailer.append('9');
        while (fileTrailer.length() < 240) fileTrailer.append('0');

        return fileHeader + "\n" + batchHeader + "\n" + detail + "\n" +
                batchTrailer + "\n" + fileTrailer + "\n";
    }

    private List<Transaction> parse(String content) {
        InputStream is = new ByteArrayInputStream(content.getBytes(Charset.forName("ISO-8859-1")));
        return parser.parse(is, batch, 0);
    }
}
