package com.finops.worker.parser;

import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/** NACHA ACH file (US): 94 characters per line, amounts in cents. */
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
        var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.US_ASCII));
        String company = null;
        LocalDate effectiveDate = null;
        ParsedRow entry = null; // held back until its addenda records are read

        int number = 0;
        for (String text; (text = reader.readLine()) != null; ) {
            number++;
            if (text.isBlank() || text.startsWith("99")) {
                continue; // filler lines at the end of a block
            }
            FixedWidthLine line = FixedWidthLine.of(number, text, WIDTH);
            if (line.at(1) == '7' && entry != null) {
                entry = withAddenda(entry, line.optional(4, 83));
                continue;
            }
            if (entry != null) {
                sink.row(entry);
                entry = null;
            }
            switch (line.at(1)) {
                case '5' -> {
                    if ("IAT".equals(line.field(51, 53))) {
                        throw new StatementFormatException(number, "International ACH batches (IAT) are not supported");
                    }
                    company = line.optional(5, 20);
                    effectiveDate = line.date(70, 75, DATE);
                }
                case '6' -> {
                    if (effectiveDate == null) {
                        throw new StatementFormatException(number, "Entry before the first batch header");
                    }
                    entry = entry(line, company, effectiveDate);
                }
                default -> { } // file header and control records
            }
        }
        if (entry != null) {
            sink.row(entry);
        }
    }

    /** @return null for a prenote, a test entry without money */
    private static ParsedRow entry(FixedWidthLine line, String company, LocalDate date) {
        BigDecimal amount = line.amount(30, 39, 2);
        if (amount.signum() == 0) {
            return null;
        }
        // Transaction code: the last digit is 1-4 for credits and 5-9 for debits
        boolean debit = line.at(3) >= '5';
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("transactionCode", line.field(2, 3));
        raw.put("routingNumber", line.field(4, 12));
        raw.put("accountNumber", line.field(13, 29));
        raw.put("individualId", line.field(40, 54));
        raw.put("companyName", company);
        return new ParsedRow(line.number(), null, line.optional(80, 94), debit ? amount.negate() : amount,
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
}
