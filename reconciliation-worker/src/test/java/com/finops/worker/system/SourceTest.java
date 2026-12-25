package com.finops.worker.system;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class SourceTest {

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicInteger questions = new AtomicInteger();

    @AfterEach
    void stop() {
        threads.shutdownNow();
    }

    private static long in(Duration time) {
        return System.nanoTime() + time.toNanos();
    }

    @Test
    @DisplayName("100 browsers cost one question")
    void askedOnce() throws Exception {
        Source<Integer> source = new Source<>("test", () -> {
            Thread.sleep(100);
            return questions.incrementAndGet();
        }, threads, Duration.ofMinutes(1));

        List<Future<Integer>> browsers = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            browsers.add(threads.submit(() -> source.read(in(Duration.ofSeconds(5))).orElseThrow().value()));
        }
        for (Future<Integer> browser : browsers) {
            assertThat(browser.get()).isEqualTo(1);
        }
        assertThat(questions).hasValue(1);
    }

    @Test
    @DisplayName("a source that hangs holds up nobody, and the last answer keeps its time")
    void hanging() {
        CountDownLatch never = new CountDownLatch(1);
        Source<Integer> source = new Source<>("test", () -> {
            if (questions.incrementAndGet() > 1) {
                never.await();
            }
            return 7;
        }, threads, Duration.ZERO);
        Instant first = source.read(in(Duration.ofSeconds(5))).orElseThrow().time();

        long begin = System.nanoTime();
        var second = source.read(in(Duration.ofMillis(100))).orElseThrow();
        source.read(in(Duration.ofMillis(100)));

        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofSeconds(2));
        assertThat(second.value()).isEqualTo(7);
        assertThat(second.time()).isEqualTo(first);
        assertThat(questions).as("nobody asks again while the last question is open").hasValue(2);
    }

    @Test
    @DisplayName("without any answer there is no number")
    void neverAnswered() {
        AtomicBoolean works = new AtomicBoolean();
        Source<Integer> source = new Source<>("test", () -> {
            if (!works.get()) {
                throw new IllegalStateException("away");
            }
            return 7;
        }, threads, Duration.ZERO);

        assertThat(source.read(in(Duration.ofSeconds(1)))).isEmpty();
        works.set(true);
        assertThat(source.read(in(Duration.ofSeconds(1)))).isPresent();
    }

    @Test
    @DisplayName("who has failed is asked again after a second, not after the whole pause")
    void failedIsAskedSooner() throws Exception {
        Source<Integer> source = new Source<>("test", () -> {
            if (questions.incrementAndGet() == 1) {
                throw new IllegalStateException("away");
            }
            return 7;
        }, threads, Duration.ofMinutes(1));

        assertThat(source.read(in(Duration.ofSeconds(1)))).isEmpty();
        assertThat(source.read(in(Duration.ofSeconds(1)))).as("not at once").isEmpty();
        Thread.sleep(1_100);
        assertThat(source.read(in(Duration.ofSeconds(1)))).isPresent();
        source.read(in(Duration.ofSeconds(1)));
        assertThat(questions).as("after an answer the pause counts again").hasValue(2);
    }

    @Test
    @DisplayName("old, missing and impossible numbers are marked")
    void states() {
        Instant now = Instant.now();
        assertThat(Measured.of(0, now)).isEqualTo(new Measured(0.0, now, Measured.State.MEASURED));
        assertThat(Measured.of(3, now.minusSeconds(60)).state()).isEqualTo(Measured.State.OLD);
        assertThat(Measured.of(Double.NaN, now)).isEqualTo(Measured.NOT);
        assertThat(Measured.of(null, now)).isEqualTo(Measured.NOT);
        assertThat(Measured.NOT.value()).as("never a zero").isNull();
    }
}
