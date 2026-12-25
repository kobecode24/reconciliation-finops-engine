package com.finops.worker.matching;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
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

class MatcherTest {

    /** Random datasets per property. The mutation test uses fewer, because it repeats them hundreds of times. */
    private static final int DATASETS = Integer.getInteger("matcher.datasets", 500);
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
    @DisplayName("an exact sum explains a small difference, so it comes before one invoice with that difference")
    void exactSumBeforeSmallDifference() {
        assertMatch(match(bank("b", "1894.82", 0, null, "Acme"), erp("e1", "1893.11", -1, null, "ACME Ltd"),
                erp("e2", "1.71", -1, null, "ACME Ltd")), MatchRule.AGGREGATE, "0", false);
    }

    @Test
    @DisplayName("a sum without the close invoice does not explain its difference")
    void otherSumIsNoExplanation() {
        MatchResult result = match(bank("b", "99.50", 0, null, "Acme"), erp("e1", "100", 0, null, "ACME Ltd"),
                erp("e2", "60", 0, null, "ACME Ltd"), erp("e3", "39.50", 0, null, "ACME Ltd"));
        assertThat(result.groups()).singleElement().satisfies(group -> assertThat(group.rule()).isEqualTo(MatchRule.TOLERANCE));
        assertThat(result.open()).containsOnlyKeys(id("e2"), id("e3"));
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
        MatchResult result = match(bank("b", "100", 0, null, "SEPA 125"), erp("e1", "100", 1, null, "British Airways"),
                erp("e2", "100", 3, null, "Other"));
        assertThat(result.groups()).isEmpty();
        assertThat(result.open()).containsEntry(id("b"), BreakReason.AMBIGUOUS);
    }

    @Test
    @DisplayName("initials are a name that the rules do not know, so they match nobody and the model can look at them")
    void initialsAreAnotherName() {
        MatchResult result = match(bank("b", "100", 0, null, "BA 125"), erp("e", "100", 1, null, "Other"));
        assertThat(result.groups()).isEmpty();
        assertThat(result.open()).containsEntry(id("b"), BreakReason.COUNTERPARTY_MISMATCH);
    }

    @Test
    void twoEquallyGoodCandidatesGoToAPerson() {
        MatchResult result = match(bank("b", "100", 0, null, null), erp("e1", "100", 0, null, "Acme"),
                erp("e2", "100", 0, null, "Globex"));
        assertThat(result.groups()).isEmpty();
        assertThat(result.open().values()).containsOnly(BreakReason.AMBIGUOUS);
    }

    @Test
    void anInvoicePaidTwiceLeavesTheSecondPaymentOpen() {
        MatchResult result = match(bank("b1", "100", 0, "T-4711", "Acme"), bank("b2", "100", 0, "T-4712", "Acme"),
                erp("e", "100", 0, null, "Acme"));
        assertThat(result.groups()).singleElement().satisfies(group -> assertThat(group.rule()).isEqualTo(MatchRule.EXACT));
        assertThat(result.open()).hasSize(1).containsValue(BreakReason.SURPLUS);
    }

    @Test
    @DisplayName("one payment and two invoices with different numbers: which one is paid, only a person knows")
    void onePaymentForOneOfTwoInvoicesGoesToAPerson() {
        MatchResult result = match(bank("b", "100", 0, null, "Acme"), erp("e1", "100", 0, "INV-1001", "Acme"),
                erp("e2", "100", 0, "INV-1002", "Acme"));
        assertThat(result.groups()).isEmpty();
        assertThat(result.open()).hasSize(3).containsValue(BreakReason.AMBIGUOUS);
    }

    @Test
    @DisplayName("an invoice that is booked twice without a number is matched once")
    void anInvoiceBookedTwice() {
        MatchResult result = match(bank("b", "100", 0, null, "Acme"), erp("e1", "100", 0, null, "Acme"), erp("e2", "100", 0, null, "Acme"));
        assertThat(result.groups()).hasSize(1);
        assertThat(result.open()).hasSize(1).containsValue(BreakReason.SURPLUS);
    }

    @ParameterizedTest
    @CsvSource({"3, 3, 3", "5, 3, 3", "3, 5, 0"})
    @DisplayName("equal fees have a number each at the bank and none, or another one, in the ledger")
    void equalFeesOfOneDay(int paid, int booked, int matched) {
        List<Item> items = new ArrayList<>();
        for (int i = 0; i < paid; i++) {
            items.add(bank("b" + i, "-11", 0, "87010" + i, "Big Bank"));
        }
        for (int i = 0; i < booked; i++) {
            items.add(erp("e" + i, "-11", 1, "FEE-20" + i, "Big Bank Ltd"));
        }
        assertThat(match(items).groups()).hasSize(matched).allMatch(group -> group.rule() == MatchRule.EXACT);
    }

    @Test
    @DisplayName("equal payments on different days that are equally near are no equal payments")
    void equalPaymentsOfDifferentDaysGoToAPerson() {
        MatchResult result = match(bank("b1", "11", -1, "8701", "Acme"), bank("b2", "11", 1, "8702", "Acme"),
                erp("e1", "11", 0, null, "Acme"), erp("e2", "11", 0, null, "Acme"));
        assertThat(result.groups()).isEmpty();
        assertThat(result.open().values()).containsOnly(BreakReason.AMBIGUOUS);
    }

    @Test
    @DisplayName("fees of two days, booked as one sum for each day: the nearest day wins")
    void sumOfADay() {
        List<Item> items = new ArrayList<>(List.of(erp("e0", "-66", 0, null, "Big Bank"), erp("e1", "-66", 1, null, "Big Bank")));
        for (int i = 0; i < 12; i++) {
            items.add(bank("b" + i, "-11", i / 6, "87010" + i, "Big Bank"));
        }
        MatchResult result = match(items);
        assertThat(result.open()).isEmpty();
        assertThat(result.groups()).hasSize(2).allSatisfy(group -> {
            assertThat(group.rule()).isEqualTo(MatchRule.AGGREGATE);
            assertThat(group.bank()).hasSize(6).allMatch(item -> item.date().equals(group.erp().getFirst().date()));
        });
    }

    @Test
    @DisplayName("two equal sums on one day: which one it is, only a person knows")
    void sumOfADayThatIsThereTwice() {
        List<Item> items = new ArrayList<>(List.of(erp("e0", "-66", 0, "A-100", "Big Bank"), erp("e1", "-66", 0, "A-101", "Big Bank")));
        for (int i = 0; i < 6; i++) {
            items.add(bank("b" + i, "-11", 0, null, "Big Bank"));
        }
        assertThat(match(items).groups()).isEmpty();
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
            "12345,                    12345,                false",
            "3M Deutschland,           3M Company,           true",
            "GE HEALTHCARE,            GE,                   true",
            "HP INC,                   HP,                   true",
            "HP,                       HPE,                  false",
            "K+S AG,                   K + S Aktiengesellschaft, true",
            "O2,                       A1,                   false",
            "X Corp,                   X,                    true",
            "X Corp,                   Y Corp,               false"})
    void names(String a, String b, boolean similar) {
        double similarity = NameSimilarity.of(NameSimilarity.normalize(a), NameSimilarity.normalize(b));
        assertThat(similarity >= RuleSet.DEFAULT.nameSimilarity()).as("similarity %s", similarity).isEqualTo(similar);
    }

    @Test
    @DisplayName("a word that many names in the ledger have does not make two of them the same")
    void commonWords() {
        List<Item> items = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            items.add(erp("other" + i, "7", 0, null, Integer.toString(40_000 + 977 * i, 36) + "x Facility Services"));
        }
        items.add(erp("e", "100", 0, null, "Alder Facility Services"));
        items.add(bank("wrong", "100", 0, null, "Facility Services"));
        assertThat(match(items).groups()).isEmpty();
        items.add(bank("right", "100", 0, null, "ALDER FACILITY SERV"));
        assertThat(match(items).groups()).singleElement().satisfies(group ->
                assertThat(group.bank()).extracting(Item::id).containsExactly(id("right")));
    }

    @ParameterizedTest
    @CsvSource({"3M COMPANY, false", "HP INC, false", "EY, false", "X Corp, false", "'SEPA TRANSFER 4711', true", "'', true"})
    @DisplayName("a short name is a name: the same amount is not enough. Only an unknown name fits everybody")
    void shortNames(String name, boolean fits) {
        assertThat(match(bank("b", "100", 0, null, "Brush Materials"), erp("e", "100", 0, null, name)).groups().isEmpty()).isNotEqualTo(fits);
    }

    // ── Properties, checked with random data ──────────────────────────

    @Test
    @DisplayName("the order of the items never changes the result")
    void orderDoesNotMatter() {
        for (int seed = 0; seed < DATASETS; seed++) {
            Random random = new Random(seed);
            List<Item> items = randomItems(random, 40);
            Set<String> expected = describe(match(items));
            Collections.shuffle(items, random);
            assertThat(describe(match(items))).as("seed %s", seed).isEqualTo(expected);
        }
    }

    @Test
    @DisplayName("other ids never change the result: nothing may depend on where a search in a hash map begins")
    void idsDoNotMatter() {
        for (int seed = 0; seed < DATASETS; seed++) {
            List<Item> items = randomItems(new Random(seed), 60);
            List<String> expected = contents(match(items));
            for (int other = 0; other < 5; other++) {
                String prefix = other + "-" + seed + "-";
                List<Item> renamed = items.stream().map(item -> new Item(id(prefix + item.id()), item.side(), item.amount(), item.currency(),
                        item.date(), item.reference(), item.name(), item.description())).toList();
                assertThat(contents(match(renamed))).as("seed %s", seed).isEqualTo(expected);
            }
        }
    }

    @Test
    @DisplayName("found with real accounts: of several sums that fit, the same two are found every time")
    void idsDoNotMatterForGroups() {
        Set<List<String>> results = new HashSet<>();
        for (int other = 0; other < 20; other++) {
            // 30 can be 20 and 10 in four ways. Whether the later 20 counts as doubtful decides about 27, which is 20 and 7
            results.add(contents(match(bank(other + "a", "30", 0, null, "Acme"), bank(other + "b", "27", 60, null, "Acme"),
                    erp(other + "c", "20", -40, null, "Acme"), erp(other + "d", "20", 40, null, "Acme"),
                    erp(other + "e", "10", 1, null, "Acme"), erp(other + "f", "10", 2, null, "Acme"),
                    erp(other + "g", "7", 60, null, "Acme"))));
        }
        assertThat(results).hasSize(1);
    }

    @Test
    @DisplayName("every item is in exactly one group or open, and every group keeps the rules")
    void resultIsCompleteAndValid() {
        for (int seed = 0; seed < DATASETS; seed++) {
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

    /** What {@link #describe} says, but with the values of the items and not their ids. */
    private static List<String> contents(MatchResult result) {
        return result.groups().stream().map(group -> group.rule() + " " + Stream.concat(group.bank().stream(), group.erp().stream())
                .map(item -> String.join(" ", item.side().name(), item.amount().toString(), item.currency(), item.date().toString(),
                        String.valueOf(item.reference()), String.valueOf(NameSimilarity.normalize(item.name())))).sorted().toList()).sorted().toList();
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
