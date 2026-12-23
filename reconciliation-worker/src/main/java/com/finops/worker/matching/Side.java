package com.finops.worker.matching;

public enum Side {
    BANK,
    ERP;

    public Side other() {
        return this == BANK ? ERP : BANK;
    }
}
