package com.finops.worker.parser;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Reads dates of files that do not define a format. 03/04/2026 is March 4th in the US and April
 * 3rd elsewhere; such a date is refused, because guessing would silently move transactions.
 */
final class DateParser {

    private static final List<DateTimeFormatter> UNAMBIGUOUS = Stream.of(
            "uuuu-MM-dd", "uuuuMMdd", "uuuu/MM/dd", "d.M.uuuu", "d-M-uuuu").map(DateParser::strict).toList();
    private static final DateTimeFormatter DAY_FIRST = strict("d/M/uuuu");
    private static final DateTimeFormatter MONTH_FIRST = strict("M/d/uuuu");

    private DateParser() {
    }

    static LocalDate parse(String value) {
        // An ISO timestamp starts with the date
        String text = value.matches("\\d{4}-\\d{2}-\\d{2}[T ].*") ? value.substring(0, 10) : value;
        for (DateTimeFormatter format : UNAMBIGUOUS) {
            LocalDate date = tryParse(text, format);
            if (date != null) {
                return date;
            }
        }
        LocalDate dayFirst = tryParse(text, DAY_FIRST);
        LocalDate monthFirst = tryParse(text, MONTH_FIRST);
        if (dayFirst == null && monthFirst == null) {
            throw new IllegalArgumentException("Invalid date '" + value + "'");
        }
        if (dayFirst != null && monthFirst != null && !dayFirst.equals(monthFirst)) {
            throw new IllegalArgumentException("Ambiguous date '" + value + "', use YYYY-MM-DD");
        }
        return Objects.requireNonNullElse(dayFirst, monthFirst);
    }

    private static LocalDate tryParse(String text, DateTimeFormatter format) {
        try {
            return LocalDate.parse(text, format);
        } catch (DateTimeException e) {
            return null;
        }
    }

    static DateTimeFormatter strict(String pattern) {
        return DateTimeFormatter.ofPattern(pattern).withResolverStyle(ResolverStyle.STRICT);
    }
}
