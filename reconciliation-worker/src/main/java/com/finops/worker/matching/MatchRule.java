package com.finops.worker.matching;

/** How a match was found. The first five are the passes of {@link Matcher}, in this order. */
public enum MatchRule {
    REFERENCE(100),
    EXACT(95),
    TOLERANCE(80),
    AGGREGATE(85),
    FX(75),
    /** Suggested by the language model. */
    AI(0),
    /** Put together by a person. */
    MANUAL(100);

    private final int confidence;

    MatchRule(int confidence) {
        this.confidence = confidence;
    }

    public int confidence() {
        return confidence;
    }
}
