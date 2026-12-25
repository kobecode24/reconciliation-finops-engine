package com.finops.worker.matching;

/** Why an item has no match. */
public enum BreakReason {
    /** Nothing on the other side comes close. */
    NO_CANDIDATE,
    /** Same amount, but the dates are too far apart. Not used if they are further apart than any rule allows. */
    DATE_OUT_OF_WINDOW,
    /** Same party, but no amount within the tolerance. */
    AMOUNT_OUT_OF_TOLERANCE,
    /** Same amount and date, but another name. */
    COUNTERPARTY_MISMATCH,
    /** Several equally good candidates. */
    AMBIGUOUS,
    /** The same payment is there more often than on the other side: paid more often than booked, or booked more often than paid. */
    SURPLUS,
    /** Too many possible combinations for one-to-many matching. */
    TOO_MANY_CANDIDATES,
    /** No exchange rate was available. */
    FX_RATE_MISSING,
    /** A person rejected the proposed match. */
    REJECTED,
    /** A person took the match apart. */
    UNMATCHED
}
