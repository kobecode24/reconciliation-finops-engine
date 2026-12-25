package com.finops.worker.system;

import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Something that is asked for numbers. However many browsers are open, it is asked once in {@code pause},
 * and by one question at a time. Nobody waits for it longer than they want: then the last answer counts, with
 * the time when it was given.
 */
@Slf4j
class Source<T> {

    /** After this an answer says nothing about now any more. */
    private static final Duration FORGET = Duration.ofMinutes(15);
    /** Whoever has failed is asked again sooner, because somebody looks at a page without numbers. */
    private static final Duration RETRY = Duration.ofSeconds(1);

    record Answer<T>(T value, Instant time) {
    }

    private final String name;
    private final Callable<T> question;
    private final Executor executor;
    private final Duration pause;

    private CompletableFuture<Void> asking;
    private long askedAt;
    private volatile Answer<T> last;

    Source(String name, Callable<T> question, Executor executor, Duration pause) {
        this.name = name;
        this.question = question;
        this.executor = executor;
        this.pause = pause;
    }

    /**
     * @param until the time of {@link System#nanoTime} at which nobody waits any more. To read several sources,
     *              {@link #ask} all of them first and give all of them the same end: then the slowest one counts, not the sum
     * @return empty if it has not answered for a long time, or never
     */
    Optional<Answer<T>> read(long until) {
        try {
            ask().get(Math.max(0, until - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            log.debug("{} has not answered in time", name);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            log.debug("{} did not answer: {}", name, e.getCause().toString());
        }
        return Optional.ofNullable(last).filter(answer -> answer.time().isAfter(Instant.now().minus(FORGET)));
    }

    /** Asks if it is time to, and does not wait. */
    synchronized CompletableFuture<Void> ask() {
        boolean due = asking == null || asking.isDone() && System.nanoTime() - askedAt >= pause().toNanos();
        if (due) {
            askedAt = System.nanoTime();
            asking = CompletableFuture.runAsync(this::answer, executor);
        }
        return asking;
    }

    private Duration pause() {
        return asking.isCompletedExceptionally() && RETRY.compareTo(pause) < 0 ? RETRY : pause;
    }

    private void answer() {
        Instant time = Instant.now(); // when it was asked: the numbers are not younger than that
        try {
            last = new Answer<>(question.call(), time);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
