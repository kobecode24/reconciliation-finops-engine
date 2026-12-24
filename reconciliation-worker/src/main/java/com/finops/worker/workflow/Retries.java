package com.finops.worker.workflow;

import com.finops.worker.service.NotFoundException;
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

    /**
     * For steps that nobody repeats by hand: a run that could not even be marked as failed would block its
     * account for ever, and a review must not end because the database is away for an hour.
     */
    static final RetryOptions UNTIL_IT_WORKS = RetryOptions.newBuilder()
            .setMaximumInterval(Duration.ofSeconds(30))
            .setDoNotRetry(NotFoundException.class.getName())
            .build();

    private Retries() {
    }
}
