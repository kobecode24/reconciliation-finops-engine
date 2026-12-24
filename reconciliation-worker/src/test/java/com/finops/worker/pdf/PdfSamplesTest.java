package com.finops.worker.pdf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** PDF files that were not made with our own test code, see samples/README.md. */
class PdfSamplesTest {

    private static final Path SAMPLES = Path.of("..", "samples");

    private final PdfStatementReader reader = new PdfStatementReader(new TextRecognition("tesseract", "eng"));

    @ParameterizedTest
    @CsvSource({"made-up-us-bank.pdf,10,84913.55,99242.99", "made-up-indian-bank.pdf,20,31842.10,105412.10"})
    void balancesInASummary(String file, int rows, BigDecimal opening, BigDecimal closing) throws IOException {
        StatementDraft draft = reader.read(Files.readAllBytes(SAMPLES.resolve("pdf").resolve(file)));
        assertThat(draft.openingBalance()).isEqualByComparingTo(opening);
        assertThat(draft.closingBalance()).isEqualByComparingTo(closing);
        assertThat(draft.rows()).hasSize(rows);
        assertThat(draft.isCertain()).isTrue(); // so the rows add up to the closing balance
    }

    @Test
    void aWatermarkAcrossTheTableNeedsAPerson() throws IOException {
        StatementDraft draft = reader.read(Files.readAllBytes(SAMPLES.resolve("pdf/made-up-uk-bank.pdf")));
        assertThat(draft.openingBalance()).isEqualByComparingTo("248510.44");
        assertThat(draft.closingBalance()).isEqualByComparingTo("597374.29");
        assertThat(draft.isCertain()).isFalse();
        assertThat(draft.rows()).filteredOn(row -> row.doubt() != null).isNotEmpty();
    }

    @Test
    void creditCardStatementHasNoBalances() throws IOException {
        Path file = SAMPLES.resolve("downloaded/credit-card.pdf");
        assumeTrue(Files.exists(file), "Run samples/download.py for this file");
        StatementDraft draft = reader.read(Files.readAllBytes(file));
        assertThat(draft.isCertain()).isFalse();
        assertThat(draft.rows().stream().map(StatementDraft.Row::amount).filter(Objects::nonNull)).hasSizeGreaterThan(40);
    }
}
