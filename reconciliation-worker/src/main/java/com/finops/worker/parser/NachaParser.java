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
 * NACHA ACH file (US): 94 characters per line, amounts in cents. It has no balances, but totals of
 * every batch and of the file, which show whether something is missing.
 */
@Component
public class NachaParser implements StatementParser {

    private static final int WIDTH = 94;
    private static final DateTimeFormatter DATE = DateParser.strict("uuMMdd");

    @Override
    public String format() {
        return "NACHA";
    }

    @Override
    public void parse(BufferedInputStream input, StatementSink sink) throws IOException {
        var reader = new FixedWidthReader(input, WIDTH);
        FixedWidthLine header = null;
        String company = null;
        LocalDate effectiveDate = null;
        boolean correction = false;
        ParsedRow entry = null; // held back until its addenda records are read
        Totals batch = null;
        Totals file = new Totals();
        boolean complete = false;

        for (FixedWidthLine line; (line = reader.next()) != null; ) {
            if (line.text().startsWith("99")) {
                continue; // filler lines at the end of a block
            }
            if (line.at(1) == '7') {
                file.records++;
                if (batch == null) {
                    throw new StatementFormatException(line.number(), "Addenda record outside of a batch");
                }
                batch.records++;
                entry = entry == null ? null : withAddenda(entry, line.optional(4, 83));
                continue;
            }
            if (entry != null) {
                sink.row(entry);
                entry = null;
            }
            switch (line.at(1)) {
                case '1' -> header = line;
                case '5' -> {
                    requireEnd(batch, line.number());
                    String type = line.field(51, 53);
                    if ("IAT".equals(type) || "IATCOR".equals(line.field(5, 10))) {
                        throw new StatementFormatException(line.number(), "International ACH batches (IAT) are not supported");
                    }
                    if ("ADV".equals(type)) {
                        throw new StatementFormatException(line.number(), "Accounting advices (ADV) are not supported");
                    }
                    correction = "COR".equals(type);
                    company = line.optional(5, 20);
                    effectiveDate = date(header, line);
                    batch = new Totals();
                }
                case '6' -> {
                    if (batch == null) {
                        throw new StatementFormatException(line.number(), "Entry outside of a batch");
                    }
                    batch.add(line);
                    file.add(line);
                    entry = entry(line, company, effectiveDate, correction);
                }
                case '8' -> {
                    if (batch == null) {
                        throw new StatementFormatException(line.number(), "End of a batch that did not start");
                    }
                    batch.check(line, "batch", line.field(5, 10), line.field(21, 32), line.field(33, 44));
                    batch = null;
                }
                case '9' -> {
                    requireEnd(batch, line.number());
                    file.check(line, "file", line.field(14, 21), line.field(32, 43), line.field(44, 55));
                    file = new Totals();
                    complete = true;
                }
                default -> throw new StatementFormatException(line.number(), "Unknown record type '" + line.at(1) + "'");
            }
        }
        if (!complete || batch != null || file.records > 0) {
            throw new StatementFormatException("The file has no control record (type 9) at the end. It may be incomplete");
        }
    }

    private static void requireEnd(Totals batch, int line) {
        if (batch != null) {
            throw new StatementFormatException(line, "The batch before has no control record (type 8)");
        }
    }

    /** Returns often have no effective date; then the day the file was made is the closest. */
    private static LocalDate date(FixedWidthLine header, FixedWidthLine batch) {
        boolean missing = batch.field(70, 75).matches("0*");
        return missing && header != null ? header.date(24, 29, DATE) : batch.date(70, 75, DATE);
    }

    /** The last digit of the transaction code is 1-4 for credits and 5-9 for debits. */
    private static boolean isDebit(FixedWidthLine line) {
        return line.at(3) >= '5';
    }

    /** @return null for a prenote (a test entry) and for a notification of change, which move no money */
    private static ParsedRow entry(FixedWidthLine line, String company, LocalDate date, boolean correction) {
        BigDecimal amount = line.amount(30, 39, 2);
        if (amount.signum() == 0 || correction) {
            return null;
        }
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("transactionCode", line.field(2, 3));
        raw.put("routingNumber", line.field(4, 12));
        raw.put("accountNumber", line.field(13, 29));
        raw.put("individualId", line.field(40, 54));
        raw.put("companyName", company);
        return new ParsedRow(line.number(), null, line.optional(80, 94), isDebit(line) ? amount.negate() : amount,
                "USD", date, line.optional(55, 76), company, raw);
    }

    private static ParsedRow withAddenda(ParsedRow row, String text) {
        if (text == null) {
            return row;
        }
        String description = row.description() == null ? text : row.description() + " " + text;
        return new ParsedRow(row.line(), row.sourceType(), row.reference(), row.amount(), row.currency(),
                row.date(), row.counterparty(), description, row.raw());
    }

    private static final class Totals {
        private int records;
        private BigDecimal debit = BigDecimal.ZERO;
        private BigDecimal credit = BigDecimal.ZERO;

        private void add(FixedWidthLine entry) {
            records++;
            BigDecimal amount = entry.amount(30, 39, 0);
            if (isDebit(entry)) {
                debit = debit.add(amount);
            } else {
                credit = credit.add(amount);
            }
        }

        private void check(FixedWidthLine line, String part, String records, String debit, String credit) {
            compare(line, part, "entries", this.records, records);
            compare(line, part, "cents of debits", this.debit.longValueExact(), debit);
            compare(line, part, "cents of credits", this.credit.longValueExact(), credit);
        }

        private static void compare(FixedWidthLine line, String part, String what, long found, String expected) {
            // Some programs leave the totals empty
            if (!expected.isEmpty() && (!expected.matches("\\d+") || Long.parseLong(expected) != found)) {
                throw new StatementFormatException(line.number(),
                        "The %s should have %s %s, but has %d. Lines may be missing".formatted(part, expected, what, found));
            }
        }
    }
}
