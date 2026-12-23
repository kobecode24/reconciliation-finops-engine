package com.finops.worker.domain.enums;

public enum BatchStatus {
    PENDING,
    PROCESSING,
    /** Read from a PDF, but not with certainty: a person has to check the rows. */
    NEEDS_REVIEW,
    IMPORTED,
    FAILED
}
