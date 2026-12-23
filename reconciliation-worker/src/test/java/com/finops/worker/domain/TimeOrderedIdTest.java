package com.finops.worker.domain;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TimeOrderedIdTest {

    @Test
    void isAValidVersion7Id() {
        long before = System.currentTimeMillis();
        UUID id = TimeOrderedId.next();
        assertThat(id.version()).isEqualTo(7);
        assertThat(id.variant()).isEqualTo(2);
        assertThat(id.getMostSignificantBits() >>> 16).isBetween(before, System.currentTimeMillis());
    }

    @Test
    void laterIdsAreLargerAndNoneRepeats() throws InterruptedException {
        String first = TimeOrderedId.next().toString();
        Thread.sleep(2);
        assertThat(TimeOrderedId.next().toString()).isGreaterThan(first);
        Set<UUID> ids = new HashSet<>();
        for (int i = 0; i < 100_000; i++) {
            ids.add(TimeOrderedId.next());
        }
        assertThat(ids).hasSize(100_000);
    }
}
