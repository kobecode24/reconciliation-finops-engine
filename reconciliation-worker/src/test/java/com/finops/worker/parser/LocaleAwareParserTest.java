package com.finops.worker.parser;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link LocaleAwareParser} — the financial amount parser used
 * by every parser in the system. A single bug here silently corrupts thousands
 * of transaction amounts across all formats.
 *
 * <p><strong>Refinement #7:</strong> Uses named parameterized test for readable CI logs.
 */
@DisplayName("LocaleAwareParser — International Amount Parsing")
class LocaleAwareParserTest {

    private LocaleAwareParser parser;

    @BeforeEach
    void setUp() {
        parser = new LocaleAwareParser();
    }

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
            "'1\\'000.50',  1000.50",
    })
    @DisplayName("Standard locale formats parse correctly")
    void testStandardLocaleFormats(String input, String expected) {
        assertThat(parser.parseAmount(input))
                .isEqualByComparingTo(new BigDecimal(expected));
    }

    // ── Sign Indicators ─────────────────────────────────────────────

    @ParameterizedTest(name = "[{index}] \"{0}\" → {1}")
    @CsvSource({
            // Accounting negative
            "'(500.00)',    -500.00",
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
        assertThat(parser.parseAmount(input))
                .isEqualByComparingTo(new BigDecimal(expected));
    }

    // ── Edge Cases ──────────────────────────────────────────────────

    @Test
    @DisplayName("Pure digits (BAI2 cents style) — no division, just raw number")
    void testPureDigitsNoDivision() {
        assertThat(parser.parseAmount("50000"))
                .isEqualByComparingTo(new BigDecimal("50000"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @DisplayName("Null and empty input returns BigDecimal.ZERO")
    void testNullAndEmptyReturnsZero(String input) {
        assertThat(parser.parseAmount(input))
                .isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("Blank / whitespace-only input returns BigDecimal.ZERO")
    void testBlankReturnsZero() {
        assertThat(parser.parseAmount("   "))
                .isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("Ambiguous single comma + 3 digits = US thousands (1,500 → 1500)")
    void testAmbiguousSingleCommaThousands() {
        // "1,500" — single comma with exactly 3 digits after → US thousands convention
        assertThat(parser.parseAmount("1,500"))
                .isEqualByComparingTo(new BigDecimal("1500"));
    }

    @Test
    @DisplayName("Single comma + 2 digits = EU decimal (1,50 → 1.50)")
    void testEUDecimalTwoDigits() {
        // "1,50" — only 2 digits after comma → EU decimal separator
        assertThat(parser.parseAmount("1,50"))
                .isEqualByComparingTo(new BigDecimal("1.50"));
    }

    @Test
    @DisplayName("Multiple periods = thousands separator (1.000.500 → 1000500)")
    void testMultiplePeriodsAreThousands() {
        assertThat(parser.parseAmount("1.000.500"))
                .isEqualByComparingTo(new BigDecimal("1000500"));
    }

    @Test
    @DisplayName("Multiple commas = thousands separator (1,000,500 → 1000500)")
    void testMultipleCommasAreThousands() {
        assertThat(parser.parseAmount("1,000,500"))
                .isEqualByComparingTo(new BigDecimal("1000500"));
    }

    @Test
    @DisplayName("Large amount US format with decimals")
    void testLargeAmountUS() {
        assertThat(parser.parseAmount("1,234,567.89"))
                .isEqualByComparingTo(new BigDecimal("1234567.89"));
    }

    @Test
    @DisplayName("Large amount EU format with decimals")
    void testLargeAmountEU() {
        assertThat(parser.parseAmount("1.234.567,89"))
                .isEqualByComparingTo(new BigDecimal("1234567.89"));
    }
}
