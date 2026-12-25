package com.finops.worker.system;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Duration;
import java.time.Instant;

/**
 * A number and when it was measured. If nobody measured it, there is no number: never a zero instead.
 *
 * @param value      null if it was not measured
 * @param measuredAt null if it was not measured
 */
public record Measured(@Schema(nullable = true) Double value, @Schema(nullable = true) Instant measuredAt, State state) {

    /**
     * OLD: the source has not answered since, so the number may be wrong by now. NO_ANSWER: there is a source, but it has
     * not answered yet, or not for a long time. NOT_MEASURED: nobody measures it here.
     */
    public enum State { MEASURED, OLD, NO_ANSWER, NOT_MEASURED }

    static final Measured NOT = new Measured(null, null, State.NOT_MEASURED);
    static final Measured SILENT = new Measured(null, null, State.NO_ANSWER);

    static final Duration FRESH = Duration.ofSeconds(45);

    static Measured of(Number value, Instant measuredAt) {
        if (value == null || measuredAt == null || !Double.isFinite(value.doubleValue())) {
            return NOT; // Prometheus divides by zero if nothing happened
        }
        return new Measured(value.doubleValue(), measuredAt, state(measuredAt));
    }

    static State state(Instant measuredAt) {
        return measuredAt.isBefore(Instant.now().minus(FRESH)) ? State.OLD : State.MEASURED;
    }
}
