package com.finops.worker.service;

import com.finops.worker.matching.Item;
import com.finops.worker.matching.ItemReader;
import com.finops.worker.matching.MatchResult;
import com.finops.worker.matching.Matcher;
import com.finops.worker.matching.RuleSet;
import com.finops.worker.matching.Side;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The {@link ItemBudget} promises that a run it lets through does not run out of memory. */
class MatcherMemoryTest {

    private static final int PAIRS = 60_000;

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"C", "\u03A9"}) // Java needs one byte for a Latin letter and two for a Greek one
    @DisplayName("what the budget allows fits into the heap, even if no text repeats")
    void fits(String letter) throws IOException, InterruptedException {
        long heap = new ItemBudget.Size(2 * PAIRS, textBytes(items(letter.charAt(0)))).bytes();
        Process java = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx" + heap / 1024 + "k", "-cp", System.getProperty("java.class.path"), MatcherMemoryTest.class.getName(), "" + (int) letter.charAt(0))
                .redirectErrorStream(true).start();
        String output = new String(java.getInputStream().readAllBytes());
        assertThat(java.waitFor()).as(output).isZero();
    }

    /** Runs in a process of its own, with exactly this heap. */
    public static void main(String[] arguments) {
        MatchResult result = Matcher.match(items((char) Integer.parseInt(arguments[0])), RuleSet.DEFAULT, (from, to, date) -> Optional.empty());
        if (result.groups().size() != PAIRS) {
            throw new IllegalStateException(result.groups().size() + " matches");
        }
    }

    private static List<Item> items(char letter) {
        ItemReader reader = new ItemReader();
        List<Item> items = new ArrayList<>();
        String text = String.valueOf(letter).repeat(200); // as long as in statements of banks
        for (int i = 0; i < PAIRS; i++) {
            LocalDate day = LocalDate.of(2026, 1, 1).plusDays(i % 300);
            BigDecimal amount = BigDecimal.valueOf(1000 + i, 4);
            String name = letter + " company number " + i;
            items.add(reader.item(UUID.randomUUID(), Side.ERP, amount, new String("USD"), day, "INV-2026-" + i, name, "Department " + i + text));
            items.add(reader.item(UUID.randomUUID(), Side.BANK, amount, new String("USD"), day.plusDays(2), "BANK-REFERENCE-" + i,
                    name.toUpperCase(), "TRANSFER FOR INV-2026-" + i + " OF " + name.toUpperCase() + text));
        }
        return items;
    }

    /** Like the query in {@link MatchingService}. */
    private static long textBytes(List<Item> items) {
        return items.stream().map(item -> item.reference() + item.name() + item.description())
                .mapToLong(text -> text.length() * (text.chars().allMatch(letter -> letter < 256) ? 1L : 2L)).sum();
    }
}
