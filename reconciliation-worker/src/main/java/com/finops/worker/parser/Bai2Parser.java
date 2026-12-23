package com.finops.worker.parser;

import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * BAI2 cash management file (US). A record is a comma-separated line that ends with "/" and can
 * go on in 88 records. Amounts are in the smallest unit of the currency.
 */
@Component
public class Bai2Parser implements StatementParser {

    private static final DateTimeFormatter DATE = DateParser.strict("uuMMdd");

    @Override
    public String format() {
        return "BAI2";
    }

    @Override
    public void parse(BufferedInputStream input, StatementSink sink) throws IOException {
        var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.US_ASCII));
        State state = new State(sink);
        StringBuilder record = new StringBuilder();
        int start = 0;
        int number = 0;
        for (String text; (text = reader.readLine()) != null; ) {
            number++;
            text = text.strip();
            if (text.isEmpty()) {
                continue;
            }
            if (text.startsWith("88,") && !record.isEmpty()) {
                // "/" ends the fields of a line, so the next one starts a new field. Without it
                // the text of a transaction simply goes on.
                boolean endOfFields = record.charAt(record.length() - 1) == '/';
                if (endOfFields) {
                    record.setLength(record.length() - 1);
                }
                record.append(endOfFields ? "," : " ").append(text.substring(3));
                continue;
            }
            state.accept(start, record.toString());
            record.setLength(0);
            record.append(text);
            start = number;
        }
        state.accept(start, record.toString());
    }

    private static final class State {
        private final StatementSink sink;
        private LocalDate date;
        private String groupCurrency = "USD";
        private String currency = "USD";
        private String account;
        private BigDecimal closing;

        private State(StatementSink sink) {
            this.sink = sink;
        }

        private void accept(int line, String record) {
            if (record.isEmpty()) {
                return;
            }
            String content = record.endsWith("/") ? record.substring(0, record.length() - 1) : record;
            String[] fields = content.split(",", -1);
            switch (fields[0]) {
                case "02" -> {
                    date = parseDate(line, field(fields, 4));
                    groupCurrency = field(fields, 6).isEmpty() ? "USD" : field(fields, 6);
                }
                case "03" -> startAccount(line, fields);
                case "16" -> sink.row(transaction(line, content, fields));
                case "49" -> {
                    if (closing != null) {
                        sink.closing(closing);
                        closing = null;
                    }
                }
                case "01", "98", "99" -> { }
                default -> throw new StatementFormatException(line, "Unknown record type '" + fields[0] + "'");
            }
        }

        /** The account record repeats: type code, amount, item count, funds type. */
        private void startAccount(int line, String[] fields) {
            account = field(fields, 1);
            currency = field(fields, 2).isEmpty() ? groupCurrency : field(fields, 2);
            BigDecimal opening = null;
            closing = null;
            for (int i = 3; i + 1 < fields.length; i += 3 + fundsTypeLength(line, fields, i + 3)) {
                switch (fields[i]) {
                    case "010" -> opening = amount(line, fields[i + 1]);
                    case "015" -> closing = amount(line, fields[i + 1]);
                    default -> { }
                }
            }
            if (opening != null) {
                sink.opening(opening);
            } else {
                closing = null; // cannot be checked
            }
        }

        private ParsedRow transaction(int line, String content, String[] fields) {
            if (date == null || account == null) {
                throw new StatementFormatException(line, "Transaction outside of an account");
            }
            String code = field(fields, 1);
            if (!code.matches("\\d{3}")) {
                throw new StatementFormatException(line, "Invalid type code '" + code + "'");
            }
            int type = Integer.parseInt(code);
            BigDecimal amount = amount(line, field(fields, 2));
            // 100-399 and 900-919 are credits, 400-699 and 920-959 debits
            boolean debit = type >= 400 && type < 700 || type >= 920;

            int next = 3 + fundsTypeLength(line, fields, 3);
            String bankReference = field(fields, next);
            String customerReference = field(fields, next + 1);
            // The text is the last field and may contain commas
            String[] withText = content.split(",", next + 3);
            String text = withText.length > next + 2 ? withText[next + 2].strip() : "";

            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("typeCode", code);
            raw.put("account", account);
            raw.put("bankReference", bankReference);
            raw.put("customerReference", customerReference);
            return new ParsedRow(line, null,
                    !customerReference.isEmpty() ? customerReference : bankReference.isEmpty() ? null : bankReference,
                    debit ? amount.negate() : amount, currency, date,
                    text.isEmpty() ? null : text, text.isEmpty() ? null : text, raw);
        }

        /** Number of fields taken by the funds type at {@code index} and what belongs to it. */
        private static int fundsTypeLength(int line, String[] fields, int index) {
            return switch (field(fields, index)) {
                case "V" -> 3;                      // value date and time
                case "S" -> 4;                      // immediate, one day, two or more days
                case "D" -> 2 + 2 * count(line, field(fields, index + 1)); // n times days and amount
                default -> 1;
            };
        }

        private static int count(int line, String value) {
            if (!value.matches("\\d{1,3}")) {
                throw new StatementFormatException(line, "Invalid number of distributions '" + value + "'");
            }
            return Integer.parseInt(value);
        }

        private BigDecimal amount(int line, String value) {
            if (!value.matches("[+-]?\\d+")) {
                throw new StatementFormatException(line, "Invalid amount '" + value + "'");
            }
            return new BigDecimal(value).movePointLeft(decimals(line));
        }

        private int decimals(int line) {
            try {
                return Currency.getInstance(currency).getDefaultFractionDigits();
            } catch (IllegalArgumentException e) {
                throw new StatementFormatException(line, "Unknown currency '" + currency + "'");
            }
        }

        private static LocalDate parseDate(int line, String value) {
            try {
                return LocalDate.parse(value, DATE);
            } catch (DateTimeException e) {
                throw new StatementFormatException(line, "Invalid date '" + value + "'");
            }
        }

        private static String field(String[] fields, int index) {
            return index < fields.length ? fields[index].strip() : "";
        }
    }
}
