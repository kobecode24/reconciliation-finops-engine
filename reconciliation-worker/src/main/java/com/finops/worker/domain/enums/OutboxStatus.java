package com.finops.worker.domain.enums;

/**
 * Outbox event delivery states.
 *
 * <p><strong>Change 19:</strong> Added {@code IN_PROGRESS} for the three-phase
 * relay pattern: PENDING → IN_PROGRESS (claimed) → physically deleted after
 * successful Kafka publish (or back to PENDING on failure).
 */
public enum OutboxStatus {
    PENDING,
    IN_PROGRESS,
    SENT,
    FAILED
}
