package com.finops.worker.matching;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;

class MatcherTest {

    private static final LocalDate DAY = LocalDate.of(2026, 3, 10);
    private static final ExchangeRates RATES = (from, to, date) ->
            from.equals("EUR") && to.equals("USD") ? Optional.of(new BigDecimal("1.10")) : Optional.empty();

    // ── The five passes ───────────────────────────────────────────────

    @Test
    void reference() {
        assertMatch(match(bank("b", "100", 0, "inv 1001", null), erp("e", "100", -40, "INV-1001", "Acme")),
                MatchRule.REFERENCE, "0", false);
    }

    @Test
    void referenceInTheTextOfAPaymentForSeveralInvoices() {
        Item payment = new Item(id("b"), Side.BANK, new BigDecimal("300"), "USD", DAY, "TRX99887", null,
                "Payment INV-1001, INV-1002");
        MatchResult result = match(payment, erp("e1", "100", 0, "INV-1001", null), erp("e2", "200", 0, "INV-1002", null));
        assertThat(result.groups()).singleElement().satisfies(group -> {
            assertThat(group.rule()).isEqualTo(MatchRule.REFERENCE);
            assertThat(group.erp()).hasSize(2);
        });
    }

    @Test
    void sameReferenceWithAnotherAmountIsADiscrepancy() {
        assertMatch(match(bank("b", "90", 0, "INV-1001", null), erp("e", "100", 0, "INV-1001", null)),
                MatchRule.REFERENCE, "-10", true);
    }

    @Test
    void sameAmountWithinTheDateWindow() {
        assertMatch(match(bank("b", "100", 0, null, null), erp("e", "100.00", 3, null, "Acme")),
                MatchRule.EXACT, "0", false);
    }

    @Test
    void similarAmountOfTheSameParty() {
        assertMatch(match(bank("b", "-99.80", 0, null, "STRBCKS 0099"), erp("e", "-100", 1, null, "Starbucks Inc")),
                MatchRule.TOLERANCE, "0.20", false);
    }

    @Test
    void onePaymentForThreeInvoices() {
        MatchResult result = match(bank("b", "600", 0, null, "Acme"), erp("e1", "100", -20, null, "ACME Ltd"),
                erp("e2", "200", -10, null, "ACME Ltd"), erp("e3", "300", -5, null, "ACME Ltd"),
                erp("e4", "350", -5, null, "ACME Ltd"));
        assertThat(result.groups()).singleElement().satisfies(group -> {
            assertThat(group.rule()).isEqualTo(MatchRule.AGGREGATE);
            assertThat(group.erp()).extracting(Item::id).containsExactlyInAnyOrder(id("e1"), id("e2"), id("e3"));
        });
        assertThat(result.open()).containsOnlyKeys(id("e4"));
    }

    @Test
    void euroInvoicePaidInDollars() {
        Item invoice = new Item(id("e"), Side.ERP, new BigDecimal("100"), "EUR", DAY, null, "Acme", null);
        assertMatch(match(bank("b", "110.50", 1, null, "ACME"), invoice), MatchRule.FX, "0.50", false);
    }

    // ── What must not be matched ──────────────────────────────────────

    @Test
    void withoutANameTheNearestDateIsNoReason() {
        MatchResult result = match(bank("b", "100", 0, null, "BA 125"), erp("e1", "100", 1, null, "British Airways"),
                erp("e2", "100", 3, null, "Other"));
        assertThat(result.groups()).isEmpty();
        assertThat(result.open()).containsEntry(id("b"), BreakReason.AMBIGUOUS);
    }

    @Test
    void twoEquallyGoodCandidatesGoToAPerson() {
        MatchResult result = match(bank("b", "100", 0, null, null), erp("e1", "100", 0, null, "Acme"),
                erp("e2", "100", 0, null, "Globex"));
        assertThat(result.groups()).isEmpty();
        assertThat(result.open().values()).containsOnly(BreakReason.AMBIGUOUS);
    }

    @Test
    void anInvoicePaidTwiceGoesToAPerson() {
        MatchResult result = match(bank("b1", "100", 0, null, "Acme"), bank("b2", "100", 0, null, "Acme"),
                erp("e", "100", 0, null, "Acme"));
        assertThat(result.groups()).isEmpty();
        assertThat(result.open()).hasSize(3);
    }

    @Test
    void equalItemsInEqualNumberAreMatched() {
        MatchResult result = match(bank("b1", "3.50", 0, null, "Cafe"), bank("b2", "3.50", 0, null, "Cafe"),
                erp("e1", "3.50", 0, null, "Cafe"), erp("e2", "3.50", 0, null, "Cafe"));
        assertThat(result.groups()).hasSize(2);
    }

    @Test
    void theClosestDateWins() {
        MatchResult result = match(bank("b1", "50", 0, null, "Rent"), bank("b2", "50", 2, null, "Rent"),
                erp("e1", "50", 0, null, "Rent"), erp("e2", "50", 2, null, "Rent"));
        assertThat(result.groups()).extracting(group -> group.bank().getFirst().id() + ">" + group.erp().getFirst().id())
                .containsExactlyInAnyOrder(id("b1") + ">" + id("e1"), id("b2") + ">" + id("e2"));
    }

    @Test
    void severalPossibleCombinationsGoToAPerson() {
        MatchResult result = match(bank("b", "300", 0, null, "Acme"), erp("e1", "100", 0, null, "Acme"),
                erp("e2", "200", 0, null, "Acme"), erp("e3", "150", 0, null, "Acme"), erp("e4", "150", 1, null, "Acme"));
        assertThat(result.groups()).isEmpty();
        assertThat(result.open()).containsEntry(id("b"), BreakReason.AMBIGUOUS);
    }

    @Test
    void moneyInIsNeverMatchedWithMoneyOut() {
        assertThat(match(bank("b", "100", 0, "INV-1001", "Acme"), erp("e", "-100", 0, "INV-1001", "Acme")).groups())
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
            "100, 20, Acme,   DATE_OUT_OF_WINDOW",
            "100, 0,  Globex, COUNTERPARTY_MISMATCH",
            "150, 0,  Acme,   AMOUNT_OUT_OF_TOLERANCE",
            "150, 0,  Globex, NO_CANDIDATE"})
    void everyOpenItemHasAReason(String amount, int day, String name, BreakReason reason) {
        MatchResult result = match(bank("b", "100", 0, null, "Acme"), erp("e", amount, day, null, name));
        assertThat(result.open()).containsEntry(id("b"), reason).containsEntry(id("e"), reason);
    }

    @Test
    void missingExchangeRate() {
        Item invoice = new Item(id("e"), Side.ERP, new BigDecimal("100"), "XXX", DAY, null, "Acme", null);
        assertThat(match(bank("b", "110", 0, null, "Acme"), invoice).open())
                .containsEntry(id("b"), BreakReason.FX_RATE_MISSING);
    }

    // ── Names ─────────────────────────────────────────────────────────

    @ParameterizedTest
    @CsvSource({
            "STRBCKS 0099,             Starbucks,            true",
            "MUELLER GMBH,             Müller GmbH & Co. KG, true",
            "SEPA TRANSFER John Smith, 'Smith, John',        true",
            "AMZN Mktp,                Walmart,              false",
            "Acme Ltd,                 Globex Ltd,           false",
            "12345,                    12345,                false"})
    void names(String a, String b, boolean similar) {
        double similarity = NameSimilarity.of(NameSimilarity.normalize(a), NameSimilarity.normalize(b));
        assertThat(similarity >= RuleSet.DEFAULT.nameSimilarity()).as("similarity %s", similarity).isEqualTo(similar);
    }

    // ── Properties, checked with random data ──────────────────────────

    @Test
    @DisplayName("the order of the items never changes the result")
    void orderDoesNotMatter() {
        for (int seed = 0; seed < 500; seed++) {
            Random random = new Random(seed);
            List<Item> items = randomItems(random, 40);
            Set<String> expected = describe(match(items));
            Collections.shuffle(items, random);
            assertThat(describe(match(items))).as("seed %s", seed).isEqualTo(expected);
        }
    }

    @Test
    @DisplayName("every item is in exactly one group or open, and every group keeps the rules")
    void resultIsCompleteAndValid() {
        for (int seed = 0; seed < 500; seed++) {
            List<Item> items = randomItems(new Random(seed), 40);
            MatchResult result = match(items);

            List<UUID> seen = new ArrayList<>(result.open().keySet());
            for (MatchResult.Group group : result.groups()) {
                Stream.concat(group.bank().stream(), group.erp().stream()).forEach(item -> seen.add(item.id()));
                assertThat(group.bank()).isNotEmpty().allMatch(item -> item.side() == Side.BANK);
                assertThat(group.erp()).isNotEmpty().allMatch(item -> item.side() == Side.ERP);
                if (!group.discrepancy() && group.rule() != MatchRule.FX) {
                    assertThat(group.residual().abs()).as("seed %s", seed)
                            .isLessThanOrEqualTo(RuleSet.DEFAULT.amountToleranceAbsolute());
                }
                if (group.bank().size() + group.erp().size() > 2) {
                    assertThat(group.residual()).isEqualByComparingTo("0");
                }
            }
            assertThat(seen).as("seed %s", seed)
                    .containsExactlyInAnyOrderElementsOf(items.stream().map(Item::id).toList());
        }
    }

    @Test
    void twentyThousandItemsTakeSeconds() {
        Random random = new Random(1);
        List<Item> items = new ArrayList<>();
        for (int i = 0; i < 10_000; i++) {
            String amount = String.valueOf(random.nextInt(1, 1_000_000) / 100.0);
            int day = random.nextInt(28);
            String name = "Company " + Integer.toString(random.nextInt(2_000) + 50_000, 36);
            items.add(bank("b" + i, amount, day, null, name));
            items.add(erp("e" + i, amount, day + random.nextInt(3), null, name));
        }
        MatchResult result = assertTimeout(Duration.ofSeconds(30), () -> match(items));
        assertThat(result.groups()).hasSizeGreaterThan(9_500);
    }

    // ── Helpers ───────────────────────────────────────────────────────

    /** Few distinct values, so that collisions and ties are frequent. */
    private static List<Item> randomItems(Random random, int count) {
        String[] names = {"Acme", "ACME Ltd", "Globex", "Initech", null};
        String[] amounts = {"100", "100.20", "200", "300", "50", "150", "110"};
        List<Item> items = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            items.add(new Item(id("r" + i), random.nextBoolean() ? Side.BANK : Side.ERP,
                    new BigDecimal(amounts[random.nextInt(amounts.length)]),
                    random.nextInt(6) == 0 ? "EUR" : "USD", DAY.plusDays(random.nextInt(8)),
                    random.nextInt(4) == 0 ? "INV-" + (1000 + random.nextInt(6)) : null,
                    names[random.nextInt(names.length)], null));
        }
        return items;
    }

    /** Items without a visible difference are interchangeable, so ids are left out. */
    private static Set<String> describe(MatchResult result) {
        Set<String> lines = new HashSet<>();
        result.groups().forEach(group -> lines.add(group.rule() + " " + group.residual() + " "
                + Stream.concat(group.bank().stream(), group.erp().stream())
                        .map(item -> item.id().toString()).sorted().collect(Collectors.joining(","))));
        result.open().forEach((id, reason) -> lines.add(id + " " + reason));
        return lines;
    }

    private static void assertMatch(MatchResult result, MatchRule rule, String residual, boolean discrepancy) {
        assertThat(result.open()).isEmpty();
        assertThat(result.groups()).singleElement().satisfies(group -> {
            assertThat(group.rule()).isEqualTo(rule);
            assertThat(group.residual()).isEqualByComparingTo(residual);
            assertThat(group.discrepancy()).isEqualTo(discrepancy);
        });
    }

    private static MatchResult match(Item... items) {
        return match(List.of(items));
    }

    private static MatchResult match(List<Item> items) {
        return Matcher.match(items, RuleSet.DEFAULT, RATES);
    }

    private static Item bank(String id, String amount, int day, String reference, String name) {
        return new Item(id(id), Side.BANK, new BigDecimal(amount), "USD", DAY.plusDays(day), reference, name, null);
    }

    private static Item erp(String id, String amount, int day, String reference, String name) {
        return new Item(id(id), Side.ERP, new BigDecimal(amount), "USD", DAY.plusDays(day), reference, name, null);
    }

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }
}
