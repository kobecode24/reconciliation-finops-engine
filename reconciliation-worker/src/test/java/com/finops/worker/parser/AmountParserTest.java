package com.finops.worker.parser;

import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link AmountParser} — the financial amount parser used
 * by every parser in the system. A single bug here silently corrupts thousands
 * of transaction amounts across all formats.
 *
 * <p><strong>Refinement #7:</strong> Uses named parameterized test for readable CI logs.
 */
@DisplayName("AmountParser — International Amount Parsing")
class AmountParserTest {

    // ── Standard Locale Formats ─────────────────────────────────────

    @ParameterizedTest(name = "[{index}] \"{0}\" → {1}")
    @CsvSource({
            // US/UK — comma thousands, period decimal
            "'1,000.50',    1000.50",
            // DE/BR/ES (EU) — period thousands, comma decimal
            "'1.000,50',    1000.50",
            // FR/SE/NO — space thousands, comma decimal
            "'1 000,50',    1000.50",
            // CH — apostrophe thousands, period decimal
            "'1''000.50',  1000.50",
    })
    @DisplayName("Standard locale formats parse correctly")
    void testStandardLocaleFormats(String input, String expected) {
        assertThat(AmountParser.parse(input))
                .isEqualByComparingTo(new BigDecimal(expected));
    }

    // ── Sign Indicators ─────────────────────────────────────────────

    @ParameterizedTest(name = "[{index}] \"{0}\" → {1}")
    @CsvSource({
            // Accounting negative
            "'(500.00)',    -500.00",
            // SAP writes the minus at the end
            "'500.00-',    -500.00",
            // Currency symbols
            "'$1,000.50',   1000.50",
            "'-1.000,50 €', -1000.50",
            // Banking debit suffix
            "'500.00 DR',  -500.00",
            // Banking credit suffix
            "'500.00 CR',  500.00",
            // Banking debit prefix
            "'DR 500.00',  -500.00",
            // Short debit/credit indicators
            "'500.00 D',   -500.00",
            "'500.00 C',   500.00",
            // Leading minus
            "'-500.00',    -500.00",
    })
    @DisplayName("Sign indicators (accounting/CR/DR/minus) parse correctly")
    void testSignIndicators(String input, String expected) {
        assertThat(AmountParser.parse(input))
                .isEqualByComparingTo(new BigDecimal(expected));
    }

    // ── Edge Cases ──────────────────────────────────────────────────

    @Test
    @DisplayName("Pure digits (BAI2 cents style) — no division, just raw number")
    void testPureDigitsNoDivision() {
        assertThat(AmountParser.parse("50000"))
                .isEqualByComparingTo(new BigDecimal("50000"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @DisplayName("Null and empty input returns BigDecimal.ZERO")
    void testNullAndEmptyReturnsZero(String input) {
        assertThat(AmountParser.parse(input))
                .isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("Blank / whitespace-only input returns BigDecimal.ZERO")
    void testBlankReturnsZero() {
        assertThat(AmountParser.parse("   "))
                .isEqualByComparingTo(BigDecimal.ZERO);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.500", "1,500", "-12.345", "(999,999)", "1.500 DR", "+1.500"})
    @DisplayName("an amount that can be 1500 or 1.5 is refused, unless the file has shown what is right")
    void unclear(String value) {
        assertThatThrownBy(() -> AmountParser.parse(value)).isInstanceOf(AmountParser.UnclearAmountException.class)
                .hasMessageContaining(value).hasMessageContaining("two decimals");
        char mark = value.contains(".") ? '.' : ',';
        BigDecimal small = AmountParser.parse(value, mark);
        BigDecimal large = AmountParser.parse(value, mark == '.' ? ',' : '.');
        assertThat(large).isEqualByComparingTo(small.movePointRight(3));
        assertThat(AmountParser.decimalMarkOf(value)).isNull();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"0.500|0.5|.", "0,500|0.5|,", "1234.500|1234.5|.", "1234,500|1234.5|,", "12,50|12.5|,", "1.234,56|1234.56|,",
            "1.234.567|1234567|,", "1,234,567|1234567|.", "1 500,125|1500.125|,"})
    @DisplayName("an amount that shows where its decimals are is clear")
    void clear(String value, BigDecimal expected, char mark) {
        assertThat(AmountParser.parse(value)).isEqualByComparingTo(expected);
        assertThat(AmountParser.decimalMarkOf(value)).isEqualTo(mark);
        assertThatThrownBy(() -> AmountParser.parse(value, mark == '.' ? ',' : '.')).hasMessageContaining("others in this file");
    }

    @Test
    @DisplayName("Single comma + 2 digits = EU decimal (1,50 → 1.50)")
    void testEUDecimalTwoDigits() {
        // "1,50" — only 2 digits after comma → EU decimal separator
        assertThat(AmountParser.parse("1,50"))
                .isEqualByComparingTo(new BigDecimal("1.50"));
    }

    @Test
    @DisplayName("Multiple periods = thousands separator (1.000.500 → 1000500)")
    void testMultiplePeriodsAreThousands() {
        assertThat(AmountParser.parse("1.000.500"))
                .isEqualByComparingTo(new BigDecimal("1000500"));
    }

    @Test
    @DisplayName("Multiple commas = thousands separator (1,000,500 → 1000500)")
    void testMultipleCommasAreThousands() {
        assertThat(AmountParser.parse("1,000,500"))
                .isEqualByComparingTo(new BigDecimal("1000500"));
    }

    @Test
    @DisplayName("Large amount US format with decimals")
    void testLargeAmountUS() {
        assertThat(AmountParser.parse("1,234,567.89"))
                .isEqualByComparingTo(new BigDecimal("1234567.89"));
    }

    @Test
    @DisplayName("Large amount EU format with decimals")
    void testLargeAmountEU() {
        assertThat(AmountParser.parse("1.234.567,89"))
                .isEqualByComparingTo(new BigDecimal("1234567.89"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"12..34", "1.23.456,00", "1,23,45", "1234,567.00", "1,2345.00"})
    @DisplayName("a typing error is refused, not read as another amount")
    void wrongGroups(String value) {
        assertThatThrownBy(() -> AmountParser.parse(value)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"1,00,000.50|100000.50", "1.234.567,8|1234567.8", "+31070,11|31070.11", "\u2212266,40|-266.40"})
    void otherNotations(String value, BigDecimal expected) {
        assertThat(AmountParser.parse(value)).isEqualByComparingTo(expected);
    }
}
