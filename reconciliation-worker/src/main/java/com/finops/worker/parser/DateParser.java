package com.finops.worker.parser;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Reads dates of files that do not define a format. 03/04/2026 is March 4th in the US and April
 * 3rd elsewhere. Another date of the same column, such as 25/03/2026, can settle it. Otherwise it is
 * refused, because guessing would silently move transactions.
 */
final class DateParser {

    private static final List<DateTimeFormatter> UNAMBIGUOUS = Stream.of(
            "uuuu-MM-dd", "uuuuMMdd", "uuuu/MM/dd", "d.M.uuuu", "d.M.uu", "d-M-uuuu", "d-MMM-uuuu", "d MMM uuuu",
            "MMM d, uuuu").map(DateParser::strict).toList();
    private static final DateTimeFormatter DAY_FIRST = strict("d/M/[uuuu][uu]");
    private static final DateTimeFormatter MONTH_FIRST = strict("M/d/[uuuu][uu]");

    private DateParser() {
    }

    /** @param order what other dates of the same column say, or null */
    static LocalDate parse(String value, Order order) {
        // An ISO timestamp starts with the date
        String text = value.matches("\\d{4}-\\d{2}-\\d{2}[T ].*") ? value.substring(0, 10) : value;
        for (DateTimeFormatter format : UNAMBIGUOUS) {
            LocalDate date = tryParse(text, format);
            if (date != null) {
                return date;
            }
        }
        LocalDate dayFirst = order == Order.MONTH_FIRST ? null : tryParse(text, DAY_FIRST);
        LocalDate monthFirst = order == Order.DAY_FIRST ? null : tryParse(text, MONTH_FIRST);
        if (dayFirst == null && monthFirst == null) {
            throw new IllegalArgumentException("Invalid date '" + value + "'");
        }
        if (dayFirst != null && monthFirst != null && !dayFirst.equals(monthFirst)) {
            throw new AmbiguousDateException(value);
        }
        return Objects.requireNonNullElse(dayFirst, monthFirst);
    }

    /** @return the order that a date like 25/03/2026 proves, otherwise null */
    static Order order(String value) {
        boolean dayFirst = tryParse(value, DAY_FIRST) != null;
        boolean monthFirst = tryParse(value, MONTH_FIRST) != null;
        return dayFirst == monthFirst ? null : dayFirst ? Order.DAY_FIRST : Order.MONTH_FIRST;
    }

    enum Order {
        DAY_FIRST, MONTH_FIRST
    }

    static final class AmbiguousDateException extends IllegalArgumentException {
        private AmbiguousDateException(String value) {
            super("Ambiguous date '" + value + "', use YYYY-MM-DD");
        }
    }

    private static LocalDate tryParse(String text, DateTimeFormatter format) {
        try {
            return LocalDate.parse(text, format);
        } catch (DateTimeException e) {
            return null;
        }
    }

    static DateTimeFormatter strict(String pattern) {
        return DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT);
    }
}
