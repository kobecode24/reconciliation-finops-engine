package com.finops.worker.system;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** How often all sources are asked, and how long somebody waits for them. */
@Component
class Asking implements AutoCloseable {

    private static final Duration PAUSE = Duration.ofSeconds(5);
    private static final Duration PATIENCE = Duration.ofSeconds(2);

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    <T> Source<T> source(String name, Callable<T> question) {
        return new Source<>(name, question, threads, PAUSE);
    }

    /** Asks all of them at once, so that a slow one costs the others nothing. @return the end of the waiting */
    long all(List<? extends Source<?>> sources) {
        sources.forEach(Source::ask);
        return System.nanoTime() + PATIENCE.toNanos();
    }

    @Override
    public void close() {
        threads.shutdownNow();
    }
}
