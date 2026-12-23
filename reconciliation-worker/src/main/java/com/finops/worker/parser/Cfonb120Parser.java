package com.finops.worker.parser;

import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * CFONB 120 account statement (France): records 01 (old balance), 04 (movement), 05 (details of
 * the movement before) and 07 (new balance), 120 characters each.
 */
@Component
public class Cfonb120Parser implements StatementParser {

    private static final int WIDTH = 120;
    private static final DateTimeFormatter DATE = DateParser.strict("ddMMuu");

    @Override
    public String format() {
        return "CFONB120";
    }

    @Override
    public void parse(BufferedInputStream input, StatementSink sink) throws IOException {
        var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.ISO_8859_1));
        ParsedRow movement = null; // held back until its details are read
        int number = 0;
        for (String text; (text = reader.readLine()) != null; ) {
            number++;
            if (text.isBlank()) {
                continue;
            }
            FixedWidthLine line = FixedWidthLine.of(number, text, WIDTH);
            String type = line.field(1, 2);
            if ("05".equals(type) && movement != null) {
                movement = withDetails(movement, line.optional(49, 118));
                continue;
            }
            if (movement != null) {
                sink.row(movement);
                movement = null;
            }
            switch (type) {
                case "01" -> sink.opening(signedAmount(line));
                case "04" -> movement = movement(line);
                case "07" -> sink.closing(signedAmount(line));
                default -> throw new StatementFormatException(number, "Unknown record type '" + type + "'");
            }
        }
        if (movement != null) {
            sink.row(movement);
        }
    }

    private static ParsedRow movement(FixedWidthLine line) {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("account", line.field(22, 32));
        raw.put("operationCode", line.field(33, 34));
        raw.put("valueDate", line.field(43, 48));
        String label = line.optional(49, 79);
        String reference = line.optional(105, 120);
        return new ParsedRow(line.number(), null, reference != null ? reference : line.optional(82, 88),
                signedAmount(line), line.optional(17, 19), line.date(35, 40, DATE), label, label, raw);
    }

    private static ParsedRow withDetails(ParsedRow row, String details) {
        if (details == null) {
            return row;
        }
        String description = row.description() == null ? details : row.description() + " " + details;
        return new ParsedRow(row.line(), null, row.reference(), row.amount(), row.currency(), row.date(),
                row.counterparty(), description, row.raw());
    }

    /**
     * The last digit of the amount also holds the sign: { and A to I are 0 to 9 for credits,
     * } and J to R are 0 to 9 for debits.
     */
    private static BigDecimal signedAmount(FixedWidthLine line) {
        String field = line.field(91, 104);
        char last = field.isEmpty() ? ' ' : field.charAt(field.length() - 1);
        int credit = "{ABCDEFGHI".indexOf(last);
        int debit = "}JKLMNOPQR".indexOf(last);
        String digits = field.isEmpty() ? "" : field.substring(0, field.length() - 1) + Math.max(credit, debit);
        if ((credit < 0 && debit < 0) || !digits.matches("\\d+")) {
            throw new StatementFormatException(line.number(), "Invalid amount '" + field + "'");
        }
        int decimals = Character.isDigit(line.at(20)) ? line.at(20) - '0' : 2;
        BigDecimal amount = new BigDecimal(digits).movePointLeft(decimals);
        return debit >= 0 ? amount.negate() : amount;
    }
}
