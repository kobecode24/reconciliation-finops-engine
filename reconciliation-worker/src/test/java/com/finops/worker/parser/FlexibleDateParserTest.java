package com.finops.worker.parser;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link FlexibleDateParser} — the multi-format date parser
 * used across all banking statement parsers.
 *
 * <p><strong>Refinement #2:</strong> Includes ambiguous date trap tests
 * pinning the US-first cascade behavior (MM/dd before dd/MM).
 *
 * <p><strong>Refinement #7:</strong> Uses named parameterized test for readable CI logs.
 *
 * <p><strong>Refinement #6 (Architectural TODO):</strong> In a future iteration,
 * FlexibleDateParser should accept a Locale parameter from the Bank Profile
 * to resolve ambiguous dates deterministically.
 */
@DisplayName("FlexibleDateParser — Multi-Format Date Parsing")
class FlexibleDateParserTest {

    private FlexibleDateParser parser;

    @BeforeEach
    void setUp() {
        parser = new FlexibleDateParser();
    }

    // ── Standard Format Detection ───────────────────────────────────

    @ParameterizedTest(name = "[{index}] \"{0}\" → {1}")
    @CsvSource({
            // ISO (most specific first)
            "'2025-03-20',  2025-03-20",
            // Compact ISO (BAI2/NACHA)
            "'20250320',    2025-03-20",
            // US format (MM/dd/yyyy) — unambiguous: day=20 > 12
            "'03/20/2025',  2025-03-20",
            // EU format (dd/MM/yyyy) — unambiguous: day=20 > 12
            "'20/03/2025',  2025-03-20",
            // German dot format
            "'20.03.2025',  2025-03-20",
            // EU dash format
            "'20-03-2025',  2025-03-20",
            // MT940 (yyMMdd)
            "'250320',      2025-03-20",
            // JP/KR format
            "'2025/03/20',  2025-03-20",
    })
    @DisplayName("Standard date formats parse correctly")
    void testStandardDateFormats(String input, String expected) {
        assertThat(parser.parse(input))
                .isEqualTo(LocalDate.parse(expected));
    }

    // ── Ambiguous Date Trap (Refinement #2) ─────────────────────────

    @Test
    @DisplayName("Ambiguous date '05/06/2025' defaults to US (May 6), NOT EU (June 5)")
    void testAmbiguousDateDefaultsToUS() {
        // FlexibleDateParser cascade: MM/dd/yyyy (index 2) before dd/MM/yyyy (index 3)
        // Both day and month are ≤ 12, so both formats parse successfully.
        // US wins because it comes first in the cascade.
        LocalDate result = parser.parse("05/06/2025");
        assertThat(result).isEqualTo(LocalDate.of(2025, 5, 6)); // May 6, NOT June 5
    }

    @Test
    @DisplayName("Unambiguous high day '13/06/2025' → EU (June 13) since 13 > 12")
    void testAmbiguousDateUnambiguousHigh() {
        // 13 cannot be a month → MM/dd/yyyy throws → falls through to dd/MM/yyyy
        LocalDate result = parser.parse("13/06/2025");
        assertThat(result).isEqualTo(LocalDate.of(2025, 6, 13)); // June 13
    }

    // ── Error Cases ─────────────────────────────────────────────────

    @Test
    @DisplayName("Null input throws IllegalArgumentException")
    void testNullThrowsIAE() {
        assertThatThrownBy(() -> parser.parse(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("null or empty");
    }

    @Test
    @DisplayName("Empty string throws IllegalArgumentException")
    void testEmptyThrowsIAE() {
        assertThatThrownBy(() -> parser.parse(""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("null or empty");
    }

    @Test
    @DisplayName("Blank / whitespace throws IllegalArgumentException")
    void testBlankThrowsIAE() {
        assertThatThrownBy(() -> parser.parse("   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("null or empty");
    }

    @Test
    @DisplayName("Invalid format 'not-a-date' throws IllegalArgumentException")
    void testInvalidFormatThrowsIAE() {
        assertThatThrownBy(() -> parser.parse("not-a-date"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unable to parse date");
    }

    // ── parseOrDefault Fallback ─────────────────────────────────────

    @Test
    @DisplayName("parseOrDefault with valid date returns parsed date")
    void testParseOrDefaultValid() {
        LocalDate fallback = LocalDate.of(2000, 1, 1);
        assertThat(parser.parseOrDefault("2025-03-20", fallback))
                .isEqualTo(LocalDate.of(2025, 3, 20));
    }

    @Test
    @DisplayName("parseOrDefault with invalid date returns fallback (no exception)")
    void testParseOrDefaultInvalid() {
        LocalDate fallback = LocalDate.of(2000, 1, 1);
        assertThat(parser.parseOrDefault("not-a-date", fallback))
                .isEqualTo(fallback);
    }
}
