package com.finops.worker.workflow;

import io.temporal.common.RetryOptions;

import java.time.Duration;

/**
 * Errors that are not the user's fault are repeated for about ten minutes. That is long enough for a
 * database that moves to its replica or a storage that restarts.
 */
final class Retries {

    static final int ATTEMPTS = 24;

    static final RetryOptions FOR_TEN_MINUTES = RetryOptions.newBuilder()
            .setMaximumInterval(Duration.ofSeconds(30))
            .setMaximumAttempts(ATTEMPTS)
            .build();

    private Retries() {
    }
}
