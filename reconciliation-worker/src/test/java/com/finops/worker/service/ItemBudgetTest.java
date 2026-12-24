package com.finops.worker.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ItemBudgetTest {

    private static final Duration LONG = Duration.ofSeconds(10);

    /** Room for 200 kilobytes, 100 of them for several runs at the same time. */
    private final ItemBudget budget = new ItemBudget(200 * 1024);

    @Test
    @DisplayName("all work together stays below the limit, and nothing is left out")
    void limit() {
        AtomicInteger now = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        var work = java.util.stream.IntStream.range(0, 12).mapToObj(i -> CompletableFuture.supplyAsync(() ->
                budget.with(kilobytes(40), LONG, () -> {
                    most.accumulateAndGet(now.addAndGet(40), Math::max);
                    sleep();
                    now.addAndGet(-40);
                    return 1;
                }), Thread::startVirtualThread)).toList();
        assertThat(work.stream().mapToInt(CompletableFuture::join).sum()).isEqualTo(12);
        assertThat(most.get()).isLessThanOrEqualTo(100);
    }

    @Test
    @DisplayName("a run above the limit still runs, alone")
    void largerThanTheLimit() {
        assertThat(budget.<String>with(kilobytes(180), LONG, () -> {
            assertThatThrownBy(() -> budget.with(kilobytes(1), Duration.ofMillis(20), () -> "too early")).isInstanceOf(BusyException.class);
            return "done";
        })).isEqualTo("done");
        assertThat(budget.<String>with(kilobytes(100), Duration.ZERO, () -> "free again")).isEqualTo("free again");
    }

    @Test
    @DisplayName("a run that can never fit is refused at once, instead of stopping the worker for everybody")
    void tooLarge() {
        long fits = 200 * 1024 / ItemBudget.BYTES_PER_ITEM;
        assertThatThrownBy(() -> budget.with(new ItemBudget.Size(5_000, 0), LONG, () -> "no")).isInstanceOf(TooLargeException.class)
                .hasMessageContaining("5,000 open transactions").hasMessageContaining("memory for " + fits);
        // The same transactions with long texts
        assertThat(budget.<String>with(new ItemBudget.Size(300, 0), LONG, () -> "yes")).isEqualTo("yes");
        assertThatThrownBy(() -> budget.with(new ItemBudget.Size(300, 300 * 550), LONG, () -> "no"))
                .isInstanceOf(TooLargeException.class).hasMessageContaining("memory for 186");
    }

    @Test
    @DisplayName("a failure gives its share back")
    void failure() {
        assertThatThrownBy(() -> budget.with(kilobytes(100), LONG, () -> {
            throw new IllegalStateException();
        })).isInstanceOf(IllegalStateException.class);
        assertThat(budget.<Integer>with(kilobytes(100), Duration.ZERO, () -> 1)).isEqualTo(1);
    }

    @Test
    @DisplayName("whoever is interrupted while waiting stops waiting")
    void interrupted() throws InterruptedException {
        CountDownLatch end = new CountDownLatch(1);
        Thread holder = Thread.startVirtualThread(() -> budget.with(kilobytes(100), LONG, () -> {
            await(end);
            return 1;
        }));
        Thread.sleep(50);
        CompletableFuture<Throwable> result = new CompletableFuture<>();
        Thread waiting = Thread.startVirtualThread(() -> {
            try {
                budget.with(kilobytes(1), LONG, () -> 1);
            } catch (RuntimeException e) {
                result.complete(e);
            }
        });
        Thread.sleep(50);
        waiting.interrupt();
        assertThat(result.orTimeout(2, java.util.concurrent.TimeUnit.SECONDS).join()).isInstanceOf(BusyException.class);
        end.countDown();
        holder.join();
    }

    /** One less, because a share is rounded up. */
    private static ItemBudget.Size kilobytes(int number) {
        return new ItemBudget.Size(0, number * 1024L - 1);
    }

    private static void sleep() {
        try {
            Thread.sleep(20);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
