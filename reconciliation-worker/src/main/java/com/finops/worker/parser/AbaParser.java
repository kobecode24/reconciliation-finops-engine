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

/**
 * ABA (Cemtext) direct entry file (Australia): 120 characters per line, amounts in cents. It
 * lists payments from the view of the account that sends the file.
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
        var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.US_ASCII));
        LocalDate date = null;
        int number = 0;
        for (String text; (text = reader.readLine()) != null; ) {
            number++;
            if (text.isBlank()) {
                continue;
            }
            FixedWidthLine line = FixedWidthLine.of(number, text, WIDTH);
            switch (line.at(1)) {
                case '0' -> date = line.date(75, 80, DATE);
                case '1' -> {
                    if (date == null) {
                        throw new StatementFormatException(number, "Detail record before the header record");
                    }
                    sink.row(row(line, date));
                }
                case '7' -> { } // totals
                default -> throw new StatementFormatException(number, "Unknown record type '" + line.at(1) + "'");
            }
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
