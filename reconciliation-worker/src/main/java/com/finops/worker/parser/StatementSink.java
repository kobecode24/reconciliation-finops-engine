package com.finops.worker.parser;

import java.math.BigDecimal;

/**
 * Receives the content of a file in reading order. A file may hold several statements, each with
 * its own balances; formats without balances only call {@link #row}.
 */
public interface StatementSink {

    void opening(BigDecimal balance);

    void row(ParsedRow row);

    void closing(BigDecimal balance);
}
