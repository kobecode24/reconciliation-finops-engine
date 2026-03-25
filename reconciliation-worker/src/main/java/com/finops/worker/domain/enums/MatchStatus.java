package com.finops.worker.domain.enums;

/**
 * Transaction matching result states.
 *
 * <p><strong>AI_SUGGESTED:</strong> SOX 404 mandatory — AI-generated matches
 * remain in this state until a human analyst approves/rejects them (HITL workflow).
 * This prevents autonomous ledger closure by probabilistic models.
 */
public enum MatchStatus {
    UNMATCHED,
    MATCHED,
    DISCREPANCY,
    MANUAL_REVIEW,
    AI_SUGGESTED,

    /** HITL approved — human analyst confirmed the AI-suggested match */
    APPROVED,

    /** HITL rejected — human analyst rejected the AI-suggested match */
    REJECTED,

    /** Maker withdrew the batch before Checker reviewed (Phase 1 — Maker/Checker) */
    CANCELLED,

    /** Downstream activity failed after Checker approved (Phase 1 — Maker/Checker) */
    FAILED
}
