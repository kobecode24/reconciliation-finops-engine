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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** SWIFT MT940 customer statement. A file can contain several statements. */
@Component
public class Mt940Parser implements StatementParser {

    private static final DateTimeFormatter DATE = DateParser.strict("uuMMdd");
    private static final Pattern TAG = Pattern.compile("^:(\\d{2}[A-Z]?):(.*)$");

    /** :60F: and :62F: - 1!a6!n3!a15d */
    private static final Pattern BALANCE = Pattern.compile("^([CD])(\\d{6})([A-Z]{3})([\\d,]+)$");

    /** :61: - 6!n[4!n]2a[1!a]15d1!a3!c16x[//16x][34x], the last part on its own line */
    private static final Pattern MOVEMENT = Pattern.compile(
            "^(?<date>\\d{6})(?:\\d{4})?(?<mark>R?[CD])[A-Z]?(?<amount>\\d[\\d,]*)"
                    + "(?<type>[NFS][A-Z0-9]{3})(?<owner>.*?)(?://(?<bank>.*))?$");

    @Override
    public String format() {
        return "MT940";
    }

    @Override
    public void parse(BufferedInputStream input, StatementSink sink) throws IOException {
        var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.ISO_8859_1));
        State state = new State(sink);
        String tag = null;
        StringBuilder value = new StringBuilder();
        int tagLine = 0;
        int number = 0;
        for (String text; (text = reader.readLine()) != null; ) {
            number++;
            text = text.stripTrailing();
            Matcher next = TAG.matcher(text);
            boolean endOfMessage = text.startsWith("-}") || text.equals("-");
            if (next.matches() || endOfMessage || text.startsWith("{1:")) {
                state.accept(tagLine, tag, value.toString());
                tag = next.matches() ? next.group(1) : null;
                value.setLength(0);
                value.append(next.matches() ? next.group(2) : "");
                tagLine = number;
            } else if (tag != null) {
                value.append('\n').append(text);
            }
        }
        state.accept(tagLine, tag, value.toString());
        state.finish();
    }

    private static final class State {
        private final StatementSink sink;
        private String currency;
        private ParsedRow movement; // held back until its :86: is read
        private boolean open;       // between :60F: and :62F:

        private State(StatementSink sink) {
            this.sink = sink;
        }

        private void accept(int line, String tag, String value) {
            if (tag == null) {
                return;
            }
            if ("86".equals(tag) && movement != null) {
                movement = withInformation(movement, value);
                return;
            }
            finish();
            switch (tag) {
                case "60F" -> {
                    sink.opening(balance(line, value));
                    open = true;
                }
                case "60M" -> balance(line, value); // the page before ended with the same balance
                case "61" -> movement = movement(line, value);
                case "62F" -> {
                    if (open) {
                        sink.closing(balance(line, value));
                        open = false;
                    }
                }
                default -> { }
            }
        }

        private void finish() {
            if (movement != null) {
                sink.row(movement);
                movement = null;
            }
        }

        private BigDecimal balance(int line, String value) {
            Matcher m = BALANCE.matcher(value.strip());
            if (!m.matches()) {
                throw new StatementFormatException(line, "Invalid balance '" + value + "'");
            }
            currency = m.group(3);
            BigDecimal amount = amount(line, m.group(4));
            return m.group(1).equals("D") ? amount.negate() : amount;
        }

        private ParsedRow movement(int line, String value) {
            String[] lines = value.split("\n", 2);
            Matcher m = MOVEMENT.matcher(lines[0].strip());
            if (!m.matches()) {
                throw new StatementFormatException(line, "Invalid :61: field '" + lines[0] + "'");
            }
            if (currency == null) {
                throw new StatementFormatException(line, "Movement before the opening balance");
            }
            // RC reverses a credit, so it takes money out
            boolean debit = m.group("mark").equals("D") || m.group("mark").equals("RC");
            BigDecimal amount = amount(line, m.group("amount"));
            String owner = m.group("owner").strip();
            String bank = m.group("bank") == null ? "" : m.group("bank").strip();
            boolean hasOwner = !owner.isEmpty() && !owner.equals("NONREF");

            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("tag61", value);
            raw.put("type", m.group("type"));
            raw.put("bankReference", bank);
            return new ParsedRow(line, null, hasOwner ? owner : bank.isEmpty() ? null : bank,
                    debit ? amount.negate() : amount, currency, date(line, m.group("date")),
                    null, lines.length > 1 ? lines[1].strip() : null, raw);
        }

        private static ParsedRow withInformation(ParsedRow row, String information) {
            Map<String, Object> raw = new LinkedHashMap<>(row.raw());
            raw.put("tag86", information);
            String text = information.replace("\n", "").strip();
            return new ParsedRow(row.line(), null, row.reference(), row.amount(), row.currency(), row.date(),
                    counterparty(text), text.isEmpty() ? row.description() : text, raw);
        }

        /**
         * There is no standard for :86:. Known are the /NAME/ code word (Netherlands and others)
         * and the subfields ?32 and ?33 (Germany); otherwise the text itself is used.
         */
        private static String counterparty(String text) {
            Matcher name = Pattern.compile("/NAME/([^/]+)").matcher(text);
            if (name.find()) {
                return name.group(1).strip();
            }
            if (text.contains("?32")) {
                Matcher part = Pattern.compile("\\?3[23]([^?]*)").matcher(text);
                StringBuilder result = new StringBuilder();
                while (part.find()) {
                    result.append(part.group(1));
                }
                return result.toString().strip();
            }
            return text.isEmpty() ? null : text.substring(0, Math.min(text.length(), 100));
        }

        private static BigDecimal amount(int line, String value) {
            if (!value.matches("\\d+(,\\d*)?")) {
                throw new StatementFormatException(line, "Invalid amount '" + value + "'");
            }
            return new BigDecimal(value.endsWith(",") ? value.replace(",", "") : value.replace(',', '.'));
        }

        private static LocalDate date(int line, String value) {
            try {
                return LocalDate.parse(value, DATE);
            } catch (DateTimeException e) {
                throw new StatementFormatException(line, "Invalid date '" + value + "'");
            }
        }
    }
}
