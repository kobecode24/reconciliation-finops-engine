package com.finops.worker.domain.enums;

/** State of a match. */
public enum GroupStatus {
    PROPOSED,
    CONFIRMED,
    REJECTED,
    /** Somebody wants to take a confirmed match apart; it counts until a second person agrees. */
    UNMATCH_PROPOSED,
    UNMATCHED;

    public boolean isPending() {
        return this == PROPOSED || this == UNMATCH_PROPOSED;
    }
}
