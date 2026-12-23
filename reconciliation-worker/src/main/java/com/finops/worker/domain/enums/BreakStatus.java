package com.finops.worker.domain.enums;

public enum BreakStatus {
    OPEN,
    /** The item found its match later. */
    MATCHED,
    /** A person settled the item without a match. */
    CLOSED
}
