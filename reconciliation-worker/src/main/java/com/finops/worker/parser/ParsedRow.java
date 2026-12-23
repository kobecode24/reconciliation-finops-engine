package com.finops.worker.parser;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/**
 * One transaction as written in the file.
 *
 * @param line       where it stands in the file, for error messages
 * @param sourceType only for files that mix both sides, otherwise null
 * @param reference  null if the file has none
 * @param amount     positive for money in, negative for money out
 * @param currency   null if the file does not say
 * @param raw        the original fields, kept as evidence
 */
public record ParsedRow(
        int line,
        String sourceType,
        String reference,
        BigDecimal amount,
        String currency,
        LocalDate date,
        String counterparty,
        String description,
        Map<String, Object> raw
) {
}
