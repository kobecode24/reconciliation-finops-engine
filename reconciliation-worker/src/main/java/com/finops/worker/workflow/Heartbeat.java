package com.finops.worker.workflow;

import io.temporal.activity.Activity;
import io.temporal.activity.ActivityExecutionContext;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Tells Temporal regularly that a long activity is still running. If the worker dies, another one
 * takes over after {@link #TIMEOUT} instead of after the time limit of the whole activity.
 */
final class Heartbeat {

    static final Duration TIMEOUT = Duration.ofSeconds(30);

    private Heartbeat() {
    }

    static void during(Runnable work) {
        during(() -> {
            work.run();
            return null;
        });
    }

    static <T> T during(Supplier<T> work) {
        ActivityExecutionContext context = Activity.getExecutionContext();
        var timer = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());
        try {
            long interval = TIMEOUT.toSeconds() / 4;
            timer.scheduleAtFixedRate(() -> context.heartbeat(null), interval, interval, TimeUnit.SECONDS);
            return work.get();
        } finally {
            timer.shutdown();
        }
    }
}
