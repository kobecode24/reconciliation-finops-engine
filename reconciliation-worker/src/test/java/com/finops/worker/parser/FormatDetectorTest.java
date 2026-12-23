package com.finops.worker.parser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FormatDetectorTest {

    private static final String WIDE = " ".repeat(240);

    @ParameterizedTest
    @CsvSource(delimiter = '|', ignoreLeadingAndTrailingWhitespace = true, value = {
            "XLSX     | PK..",
            "CAMT053  | <?xml version='1.0'?>",
            "MT940    | {1:F01BANK}{2:I940}",
            "MT940    | :20:REF",
            "BAI2     | 01,BANK,CUST,260305/",
            "CSV      | date,amount"})
    void contentCountsMoreThanTheName(String format, String content) {
        String name = format.equals("CSV") ? "a.csv" : "wrong.csv";
        assertThat(detect(content, name)).isEqualTo(format);
    }

    @Test
    void fixedWidthFormats() {
        assertThat(detect(fit("00100000", 239) + "9\n", "a.txt")).isEqualTo("CNAB");
        assertThat(detect(fit("101 091000019 1234567892603020800A094101BANK", 94) + "\n5200", "a.txt")).isEqualTo("NACHA");
        assertThat(detect(fit("0130004    00001EUR2 00012345678  280226", 90) + "0000000010000{", "a.txt")).isEqualTo("CFONB120");
        assertThat(detect(fit("0                 01CBA       ACME", 80) + "\n1", "a.txt")).isEqualTo("ABA");
    }

    @Test
    void extensionDecidesWithoutHint() {
        assertThat(detect("??", "x.STA")).isEqualTo("MT940");
        assertThatThrownBy(() -> detect("??", "x.doc")).isInstanceOf(StatementFormatException.class);
    }

    @Test
    void refusesWhatNoParserCanRead() {
        assertThatThrownBy(() -> detect("01REMESSA01COBRANCA", "a.rem")).hasMessageContaining("CNAB 400");
        assertThatThrownBy(() -> detect("", "a.csv")).hasMessageContaining("empty");
    }

    private static String fit(String text, int width) {
        return (text + WIDE).substring(0, width - 1) + "X";
    }

    private static String detect(String content, String name) {
        return FormatDetector.detect(content.getBytes(StandardCharsets.ISO_8859_1), name);
    }
}
