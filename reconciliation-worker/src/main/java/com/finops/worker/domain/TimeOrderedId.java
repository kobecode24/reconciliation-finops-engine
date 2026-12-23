package com.finops.worker.domain;

import java.security.SecureRandom;
import java.util.UUID;

/**
 * Ids that begin with the time (UUID version 7, RFC 9562). New rows go to the end of an index instead
 * of a random page of it, which matters when a run stores half a million of them.
 */
public final class TimeOrderedId {

    private static final SecureRandom RANDOM = new SecureRandom();

    private TimeOrderedId() {
    }

    public static UUID next() {
        long time = System.currentTimeMillis();
        // Within a millisecond the nanoseconds keep the order
        long fraction = (System.nanoTime() / 250) & 0xFFF;
        return new UUID(time << 16 | 0x7000 | fraction, RANDOM.nextLong() >>> 2 | 0x8000000000000000L);
    }
}
