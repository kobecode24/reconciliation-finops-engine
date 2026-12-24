package com.finops.worker.parser;

import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ABA (Cemtext) direct entry file (Australia): 120 characters per line, amounts in cents. It
 * lists payments from the view of the account that sends the file. The last record has the totals.
 */
@Component
public class AbaParser implements StatementParser {

    private static final int WIDTH = 120;
    private static final DateTimeFormatter DATE = DateParser.strict("ddMMuu");

    @Override
    public String format() {
        return "ABA";
    }

    @Override
    public void parse(BufferedInputStream input, StatementSink sink) throws IOException {
        var reader = new FixedWidthReader(input, WIDTH);
        LocalDate date = null;
        BigDecimal credits = BigDecimal.ZERO;
        BigDecimal debits = BigDecimal.ZERO;
        int count = 0;
        for (FixedWidthLine line; (line = reader.next()) != null; ) {
            if (line.text().strip().equalsIgnoreCase("End-Of-File")) {
                continue; // written by some programs
            }
            switch (line.at(1)) {
                case '0' -> {
                    requireTotal(date);
                    date = line.date(75, 80, DATE);
                }
                case '1' -> {
                    if (date == null) {
                        throw new StatementFormatException(line.number(), "Detail record before the header record");
                    }
                    ParsedRow row = row(line, date);
                    count++;
                    credits = credits.add(row.amount().min(BigDecimal.ZERO).abs());
                    debits = debits.add(row.amount().max(BigDecimal.ZERO));
                    sink.row(row);
                }
                case '7' -> {
                    check(line, "records", line.field(75, 80), count);
                    check(line, "cents of credits", line.field(31, 40), credits.movePointRight(2).longValueExact());
                    check(line, "cents of debits", line.field(41, 50), debits.movePointRight(2).longValueExact());
                    date = null;
                    count = 0;
                    credits = BigDecimal.ZERO;
                    debits = BigDecimal.ZERO;
                }
                default -> throw new StatementFormatException(line.number(), "Unknown record type '" + line.at(1) + "'");
            }
        }
        requireTotal(date);
    }

    private static void requireTotal(LocalDate date) {
        if (date != null) {
            throw new StatementFormatException("The file has no total record (type 7) at the end. It may be incomplete");
        }
    }

    /** Some banks allow to leave the totals empty or zero. */
    private static void check(FixedWidthLine line, String what, String expected, long found) {
        if (!expected.matches("0*") && (!expected.matches("\\d+") || Long.parseLong(expected) != found)) {
            throw new StatementFormatException(line.number(), "The file should have %s %s, but has %d. Lines may be missing"
                    .formatted(expected, what, found));
        }
    }

    private static ParsedRow row(FixedWidthLine line, LocalDate date) {
        BigDecimal amount = line.amount(21, 30, 2);
        String code = line.field(19, 20);
        // 13 collects money from the listed account; 50 to 57 pay money to it
        boolean payment = !"13".equals(code);
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("bsb", line.field(2, 8));
        raw.put("accountNumber", line.field(9, 17));
        raw.put("transactionCode", code);
        raw.put("remitter", line.field(97, 112));
        return new ParsedRow(line.number(), null, line.optional(63, 80), payment ? amount.negate() : amount,
                "AUD", date, line.optional(31, 62), line.optional(97, 112), raw);
    }
}
