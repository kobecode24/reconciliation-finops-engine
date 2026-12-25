package com.finops.worker.matching;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Both sides of every limit in {@link RuleSet#DEFAULT}: what still matches, and what no longer does. */
class MatcherLimitsTest {

    private static final LocalDate DAY = LocalDate.of(2026, 6, 15);
    /** One euro is 1.10 dollars; other rates are unknown. */
    private static final ExchangeRates RATES = (from, to, date) -> from.equals("EUR") && to.equals("USD")
            ? Optional.of(new BigDecimal("1.10")) : Optional.empty();

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            # what                              | bank amount, days, reference, name | ledger amount, days, reference, name | rule
            same amount, 3 days                 | 100,    3, , Acme       | 100,    0, , Acme       | EXACT
            same amount, 4 days                 | 100,    4, , Acme       | 100,    0, , Acme       |
            same amount, 3 days before          | 100,   -3, , Acme       | 100,    0, , Acme       | EXACT
            same amount, other direction        | 100,    0, , Acme       | -100,   0, , Acme       |
            same amount, other name             | 100,    0, , Acme       | 100,    0, , Globex     |
            0.5 percent less                    | 99.50,  0, , Acme       | 100,    0, , Acme       | TOLERANCE
            a cent more than 0.5 percent        | 99.49,  0, , Acme       | 100,    0, , Acme       |
            0.5 percent more                    | 100.50, 0, , Acme       | 100,    0, , Acme       | TOLERANCE
            never more than 5                   | 9995,   0, , Acme       | 10000,  0, , Acme       | TOLERANCE
            a cent more than 5                  | 9994.99, 0, , Acme      | 10000,  0, , Acme       |
            similar amount, 3 days              | 99.90,  3, , Acme       | 100,    0, , Acme       | TOLERANCE
            similar amount, 4 days              | 99.90,  4, , Acme       | 100,    0, , Acme       |
            similar amount, no name             | 99.90,  0, ,            | 100,    0, , Acme       |
            same reference with 4 characters, 90 days | 70, 90, INV1, A   | 70,     0, INV-1, B     | REFERENCE
            a reference with 3 characters is too short | 70, 90, IN1, A   | 70,     0, IN-1, B      |
            same reference, 91 days             | 70,    91, INV-10, A    | 70,     0, INV-10, B    |
            same reference, other amount and name | 70,   0, INV-10, Acme | 90,     0, INV-10, Globex |
            same reference, other amount, no name | 70,   0, INV-10,      | 90,     0, INV-10, Globex | REFERENCE
            same reference, other amount        | 70,     0, INV-10, Acme | 90,     0, INV-10, Acme | REFERENCE
            same reference, other direction     | 70,     0, INV-10, A    | -70,    0, INV-10, B    |
            a word is no reference              | 70,    30, PAYMENT, A   | 70,     0, PAYMENT, B   |
            """)
    void pair(String what, String bank, String ledger, String rule) {
        MatchResult result = match(item("b", Side.BANK, "USD", bank), item("e", Side.ERP, "USD", ledger));
        assertThat(result.groups()).extracting(group -> group.rule().name())
                .isEqualTo(rule == null ? List.of() : List.of(rule));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            exactly the rate                    | 110,    0, , Acme       | 100,    0, , Acme       | FX
            1 percent of the payment less       | 108.92, 0, , Acme       | 100,    0, , Acme       | FX
            a cent more than 1 percent          | 108.91, 0, , Acme       | 100,    0, , Acme       |
            3 days                              | 110,    3, , Acme       | 100,    0, , Acme       | FX
            4 days                              | 110,    4, , Acme       | 100,    0, , Acme       |
            4 days, but the same reference      | 110,    4, INV-10, A    | 100,    0, INV-10, B    | FX
            90 days with the same reference     | 110,   90, INV-10, A    | 100,    0, INV-10, B    | FX
            91 days with the same reference     | 110,   91, INV-10, A    | 100,    0, INV-10, B    |
            other direction                     | 110,    0, , Acme       | -100,   0, , Acme       |
            """)
    void euroInvoicePaidInDollars(String what, String bank, String ledger, String rule) {
        MatchResult result = match(item("b", Side.BANK, "USD", bank), item("e", Side.ERP, "EUR", ledger));
        assertThat(result.groups()).extracting(group -> group.rule().name())
                .isEqualTo(rule == null ? List.of() : List.of(rule));
    }

    @Test
    void unknownExchangeRateIsNamedAsTheReason() {
        MatchResult result = match(item("b", Side.BANK, "GBP", "110, 0, , Acme"), item("e", Side.ERP, "EUR", "100, 0, , Acme"));
        assertThat(result.open().values()).containsOnly(BreakReason.FX_RATE_MISSING);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            two parts                           | 300, 0, , Acme | 100, 0, , Acme; 200, 0, , Acme                    | true
            45 days                             | 300, 45, , Acme | 100, 0, , Acme; 200, 0, , Acme                   | true
            46 days                             | 300, 46, , Acme | 100, 0, , Acme; 200, 0, , Acme                   | false
            a cent is missing                   | 300, 0, , Acme | 100, 0, , Acme; 199.99, 0, , Acme                 | false
            five parts                          | 31, 0, , Acme  | 1, 0, , Acme; 2, 0, , Acme; 4, 0, , Acme; 8, 0, , Acme; 16, 0, , Acme | true
            six parts are too many              | 63, 0, , Acme  | 1, 0, , Acme; 2, 0, , Acme; 4, 0, , Acme; 8, 0, , Acme; 16, 0, , Acme; 32, 1, , Acme | false
            unless they are a whole day         | 63, 0, , Acme  | 1, 0, , Acme; 2, 0, , Acme; 4, 0, , Acme; 8, 0, , Acme; 16, 0, , Acme; 32, 0, , Acme | true
            a whole day, 3 days before          | 63, 3, , Acme  | 1, 0, , Acme; 2, 0, , Acme; 4, 0, , Acme; 8, 0, , Acme; 16, 0, , Acme; 32, 0, , Acme | true
            a whole day, 4 days before          | 63, 4, , Acme  | 1, 0, , Acme; 2, 0, , Acme; 4, 0, , Acme; 8, 0, , Acme; 16, 0, , Acme; 32, 0, , Acme | false
            a whole day of somebody else        | 63, 0, , Globex | 1, 0, , Acme; 2, 0, , Acme; 4, 0, , Acme; 8, 0, , Acme; 16, 0, , Acme; 32, 0, , Acme | false
            a whole day without a name          | 63, 0, , Acme  | 1, 0, , ; 2, 0, , ; 4, 0, , ; 8, 0, , ; 16, 0, , ; 32, 0, ,             | false
            a refund is no part                 | 300, 0, , Acme | 400, 0, , Acme; -100, 0, , Acme                   | false
            somebody else is no part            | 300, 0, , Acme | 100, 0, , Acme; 200, 0, , Globex                  | false
            """)
    void onePaymentForSeveralInvoices(String what, String bank, String ledger, boolean matched) {
        List<Item> items = new ArrayList<>(List.of(item("b", Side.BANK, "USD", bank)));
        Arrays.stream(ledger.split(";")).forEach(part -> items.add(item("e" + items.size(), Side.ERP, "USD", part)));
        MatchResult result = match(items.toArray(Item[]::new));
        assertThat(!result.groups().isEmpty()).isEqualTo(matched);
        if (matched) {
            assertThat(result.open()).isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource({"20, NO_CANDIDATE", "21, TOO_MANY_CANDIDATES"})
    void moreThanTwentyCandidatesAreNotCombined(int candidates, String reason) {
        List<Item> items = new ArrayList<>(List.of(item("b", Side.BANK, "USD", "1000.01, 30, , Acme")));
        for (int i = 0; i < candidates; i++) {
            items.add(item("e" + i, Side.ERP, "USD", (100 + i) + ", 0, , Acme"));
        }
        assertThat(match(items.toArray(Item[]::new)).open()).containsEntry(id("b"), BreakReason.valueOf(reason));
    }

    @ParameterizedTest(name = "{2}")
    @CsvSource(delimiter = '|', textBlock = """
            100, 0, , Acme  | 100, 3, , Globex   | COUNTERPARTY_MISMATCH
            100, 0, , Acme  | 100, 4, , Acme     | DATE_OUT_OF_WINDOW
            100, 0, , Acme  | 100, 90, , Acme    | DATE_OUT_OF_WINDOW
            100, 0, , Acme  | 100, 91, , Acme    | NO_CANDIDATE
            100, 0, , Acme  | 100, 4, , Globex   | NO_CANDIDATE
            100, 0, , Acme  | 90, 3, , Acme      | AMOUNT_OUT_OF_TOLERANCE
            100, 0, , Acme  | 90, 4, , Acme      | NO_CANDIDATE
            100, 0, , Acme  | -90, 0, , Acme     | NO_CANDIDATE
            """)
    void reasonOfAnOpenItem(String bank, String ledger, String reason) {
        assertThat(match(item("b", Side.BANK, "USD", bank), item("e", Side.ERP, "USD", ledger)).open())
                .containsEntry(id("b"), BreakReason.valueOf(reason)).containsEntry(id("e"), BreakReason.valueOf(reason));
    }

    @Test
    void passesCanBeSwitchedOff() {
        RuleSet strict = new RuleSet(new BigDecimal("0.5"), new BigDecimal("5"), 3, 90, 0.88, 1, 45, BigDecimal.ZERO);
        List<Item> group = List.of(item("b", Side.BANK, "USD", "300, 0, , Acme"), item("e1", Side.ERP, "USD", "100, 0, , Acme"),
                item("e2", Side.ERP, "USD", "200, 0, , Acme")); // also a whole day
        List<Item> currencies = List.of(item("b", Side.BANK, "USD", "110, 0, , Acme"), item("e", Side.ERP, "EUR", "100, 0, , Acme"));
        assertThat(Matcher.match(group, strict, RATES).groups()).isEmpty();
        assertThat(Matcher.match(currencies, strict, RATES).groups()).isEmpty();
    }

    @Test
    void confidenceOfTheRules() {
        assertThat(MatchRule.REFERENCE.confidence()).isEqualTo(100);
        assertThat(MatchRule.TOLERANCE.confidence()).isLessThan(MatchRule.EXACT.confidence());
    }

    private static MatchResult match(Item... items) {
        return Matcher.match(List.of(items), RuleSet.DEFAULT, RATES);
    }

    /** @param text amount, days after {@link #DAY}, reference, name */
    private static Item item(String id, Side side, String currency, String text) {
        String[] cells = text.split(",", -1);
        return new Item(id(id), side, new BigDecimal(cells[0].strip()), currency, DAY.plusDays(Integer.parseInt(cells[1].strip())),
                cells[2].isBlank() ? null : cells[2].strip(), cells[3].isBlank() ? null : cells[3].strip(), null);
    }

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }
}
