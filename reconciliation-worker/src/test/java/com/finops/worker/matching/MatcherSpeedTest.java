package com.finops.worker.matching;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;

class MatcherSpeedTest {

    @Test
    void twentyThousandItemsTakeSeconds() {
        Random random = new Random(1);
        List<Item> items = new ArrayList<>();
        for (int i = 0; i < 10_000; i++) {
            BigDecimal amount = BigDecimal.valueOf(1 + random.nextInt(1_000_000), 2);
            LocalDate day = LocalDate.of(2026, 3, 1).plusDays(random.nextInt(28));
            String name = "Company " + Integer.toString(random.nextInt(2_000) + 50_000, 36);
            items.add(new Item(UUID.randomUUID(), Side.BANK, amount, "USD", day, null, name, null));
            items.add(new Item(UUID.randomUUID(), Side.ERP, amount, "USD", day.plusDays(random.nextInt(3)), null, name, null));
        }
        MatchResult result = assertTimeout(Duration.ofSeconds(30),
                () -> Matcher.match(items, RuleSet.DEFAULT, (from, to, date) -> Optional.empty()));
        assertThat(result.groups()).hasSizeGreaterThan(9_500);
    }
}
