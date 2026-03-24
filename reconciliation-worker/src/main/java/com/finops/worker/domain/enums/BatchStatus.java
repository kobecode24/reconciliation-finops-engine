package com.finops.worker.domain.enums;

/**
 * Batch processing lifecycle states.
 */
public enum BatchStatus {
    PENDING,
    VALIDATING,
    PROCESSING,
    MATCHED,

    /** Workflow paused — waiting for HITL approval of AI-suggested matches */
    AWAITING_REVIEW,

    COMPLETED,
    FAILED
}
