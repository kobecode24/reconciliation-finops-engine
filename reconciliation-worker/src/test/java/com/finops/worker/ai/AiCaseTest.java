package com.finops.worker.ai;

import com.finops.worker.matching.Candidates;
import com.finops.worker.matching.Item;
import com.finops.worker.matching.Matcher;
import com.finops.worker.matching.RuleSet;
import com.finops.worker.matching.Side;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Checks the labelled cases themselves, and the choice of the candidates. Needs no model. */
class AiCaseTest {

    @Test
    void thereAreAbout200Cases() {
        assertThat(AiCase.read("test")).hasSize(215);
        assertThat(AiCase.read("test")).filteredOn(c -> c.answer() == null).hasSizeGreaterThan(45);
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test"})
    @DisplayName("no case can be solved by the rules, otherwise it would never reach the model")
    void rulesSolveNoCase(String split) {
        assertThat(AiCase.read(split)).filteredOn(AiCaseTest::solvedByRules).extracting(AiCase::id).isEmpty();
    }

    private static boolean solvedByRules(AiCase c) {
        List<Item> items = new ArrayList<>(c.ledger());
        items.add(c.bank());
        return !Matcher.match(items, RuleSet.DEFAULT, (from, to, date) -> Optional.empty()).groups().isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test"})
    @DisplayName("the right answer is among the candidates, also in a ledger with thousands of items")
    void rightAnswerIsOffered(String split) {
        List<AiCase> cases = AiCase.read(split).stream().filter(c -> c.answer() != null).toList();
        List<String> missing = new ArrayList<>();
        for (AiCase c : cases) {
            List<Item> ledger = Stream.concat(c.ledger().stream(), others(c).stream()).toList();
            if (!Candidates.closest(c.bank(), ledger, c.partners(), 8).contains(c.answer())) {
                missing.add(c.id());
            }
        }
        System.out.printf("%s: right answer offered in %d of %d cases, missing %s%n",
                split, cases.size() - missing.size(), cases.size(), missing);
        assertThat(missing.size()).as("missing %s", missing).isLessThanOrEqualTo(cases.size() / 20);
    }

    @ParameterizedTest
    @CsvSource({"real-cases, dev, 60, 0, 1", "real-cases, test, 339, 4, 26", "more-cases, dev, 222, 2, 15",
            "bank-cases, dev, 54, 0, 0", "bank-cases, test, 214, 0, 0", "register-cases, test, 304, 0, 0"})
    @DisplayName("the real cases are complete, the rules solve hardly any, and the right answer is offered as often as documented")
    void realCases(String file, String split, int count, int solved, int missing) {
        List<AiCase> cases = AiCase.read(file, split);
        assertThat(cases).hasSize(count);
        assertThat(cases).filteredOn(AiCaseTest::solvedByRules).hasSizeLessThanOrEqualTo(solved);
        assertThat(cases).filteredOn(c -> c.answer() != null && !Candidates.closest(c.bank(), c.ledger(), List.of(), 8).contains(c.answer()))
                .hasSizeLessThanOrEqualTo(missing);
    }

    /** 3000 ledger items of other companies with amounts between 20 and 9000. */
    private static List<Item> others(AiCase c) {
        Random random = new Random(c.id().hashCode());
        List<Item> items = new ArrayList<>();
        for (int i = 0; i < 3000; i++) {
            Item name = c.ledger().get(random.nextInt(c.ledger().size()));
            items.add(new Item(new UUID(random.nextLong(), random.nextLong()), Side.ERP,
                    BigDecimal.valueOf(-2000 - random.nextLong(898_000), 2), "EUR", c.bank().date().minusDays(random.nextInt(60)),
                    "INV-" + (10_000 + random.nextInt(90_000)),
                    c.answer().name().equals(name.name()) ? "Unrelated Trading" : name.name(), "Supplier invoice"));
        }
        return items;
    }
}
