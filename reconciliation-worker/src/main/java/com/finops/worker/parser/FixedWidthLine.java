package com.finops.worker.parser;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * A line of a fixed-width format. Positions are 1-based and inclusive, as the bank
 * specifications print them, so that the code can be compared with them.
 */
record FixedWidthLine(int number, String text) {

    static FixedWidthLine of(int number, String text, int width) {
        return new FixedWidthLine(number, text.length() >= width ? text : text + " ".repeat(width - text.length()));
    }

    char at(int position) {
        return text.charAt(position - 1);
    }

    String field(int from, int to) {
        return text.substring(from - 1, to).strip();
    }

    /** @return the field, or null if it is empty */
    String optional(int from, int to) {
        String value = field(from, to);
        return value.isEmpty() ? null : value;
    }

    BigDecimal amount(int from, int to, int decimals) {
        String value = field(from, to);
        if (!value.matches("\\d+")) {
            throw new StatementFormatException(number, "Invalid amount '" + value + "'");
        }
        return new BigDecimal(value).movePointLeft(decimals);
    }

    LocalDate date(int from, int to, DateTimeFormatter format) {
        String value = field(from, to);
        try {
            return LocalDate.parse(value, format);
        } catch (DateTimeException e) {
            throw new StatementFormatException(number, "Invalid date '" + value + "'");
        }
    }
}
