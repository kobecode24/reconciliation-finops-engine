package com.finops.worker.service;

import com.finops.worker.matching.Item;
import com.finops.worker.matching.ItemReader;
import com.finops.worker.matching.MatchResult;
import com.finops.worker.matching.Matcher;
import com.finops.worker.matching.RuleSet;
import com.finops.worker.matching.Side;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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

    @Test
    @DisplayName("what the budget allows fits into the heap, even if no text repeats")
    void fits() throws IOException, InterruptedException {
        long heap = new ItemBudget.Size(2 * PAIRS, characters(items())).bytes();
        Process java = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx" + heap / 1024 + "k", "-cp", System.getProperty("java.class.path"), MatcherMemoryTest.class.getName())
                .redirectErrorStream(true).start();
        String output = new String(java.getInputStream().readAllBytes());
        assertThat(java.waitFor()).as(output).isZero();
    }

    /** Runs in a process of its own, with exactly this heap. */
    public static void main(String[] arguments) {
        MatchResult result = Matcher.match(items(), RuleSet.DEFAULT, (from, to, date) -> Optional.empty());
        if (result.groups().size() != PAIRS) {
            throw new IllegalStateException(result.groups().size() + " matches");
        }
    }

    private static List<Item> items() {
        ItemReader reader = new ItemReader();
        List<Item> items = new ArrayList<>();
        for (int i = 0; i < PAIRS; i++) {
            LocalDate day = LocalDate.of(2026, 1, 1).plusDays(i % 300);
            BigDecimal amount = BigDecimal.valueOf(1000 + i, 4);
            String name = "Company number " + i;
            items.add(reader.item(UUID.randomUUID(), Side.ERP, amount, new String("USD"), day, "INV-2026-" + i, name, "Department " + i));
            items.add(reader.item(UUID.randomUUID(), Side.BANK, amount, new String("USD"), day.plusDays(2), "BANK-REFERENCE-" + i,
                    name.toUpperCase(), "TRANSFER FOR INV-2026-" + i + " OF " + name.toUpperCase()));
        }
        return items;
    }

    private static long characters(List<Item> items) {
        return items.stream().mapToLong(item -> item.reference().length() + item.name().length() + item.description().length()).sum();
    }
}
