package com.finops.worker.domain.enums;

/** State of one transaction. */
public enum MatchStatus {
    UNMATCHED,
    /** Part of a proposed match that a person has to decide. */
    PROPOSED,
    MATCHED,
    /** Matched, with a difference above the tolerance that a person accepted. */
    DISCREPANCY
}
