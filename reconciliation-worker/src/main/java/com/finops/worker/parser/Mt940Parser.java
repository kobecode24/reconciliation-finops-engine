package com.finops.worker.parser;

import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** SWIFT MT940 customer statement. A file can contain several statements. */
@Component
public class Mt940Parser implements StatementParser {

    private static final DateTimeFormatter MONTH = DateParser.strict("uuMM");

    /**
     * NS is not a SWIFT field, but German and Hungarian banks use it instead of :86:. A text can
     * have ":26:" at the start of a line, for example in a time, so only known tags end a field.
     */
    private static final Pattern TAG = Pattern.compile(
            "^:(NS|940|942|13[CD]|20|21|25P?|28C?|34F|60[FM]|61|62[FM]|64|65|86|90[CD]):(.*)$");

    /** :60F: and :62F: - 1!a6!n3!a15d. Old files leave out the currency of the closing balance. */
    private static final Pattern BALANCE = Pattern.compile("^([CD])(\\d{6})([A-Z]{3})?([\\d,]+)$");

    /**
     * :61: - 6!n[4!n]2a[1!a]15d1!a3!c16x[//16x][34x], the last part on its own line. Banks also
     * write spaces instead of the entry date, around the amount and in the type.
     */
    private static final Pattern MOVEMENT = Pattern.compile(
            "^(?<date>\\d{6})(?:\\d{4}| {4})?(?<mark>R?[CD])[A-Z]? ?(?<amount>\\d[\\d,]*) ?"
                    + "(?<type>[NFS][A-Z0-9 ]{3})(?<owner>.*?)(?://(?<bank>.*))?$");
    private static final int OWNER_REFERENCE = 16;
    private static final int TEXT_LINE = 65;

    /** The owner's reference is missing or stands in :86:. */
    private static final Pattern NO_REFERENCE = Pattern.compile("|NONREF|[EK]REF\\+?");
    /** German banks number the parts of :86: with ?20, Triodos with >20. */
    private static final Pattern STRUCTURED = Pattern.compile("(?s)^\\d{3}([?>])\\d{2}.*");
    private static final String PURPOSE = "2\\d|6[0-3]";
    private static final Pattern SEPA_REFERENCE = Pattern.compile(
            "([EK]REF)\\+(.*?)(?=(?:[EKM]REF|CRED|DEBT|COAM|OAMT|SVWZ|ABWA|ABWE|IBAN|BIC)\\+|$)");
    /** Dutch banks write /EREF/reference/NAME/name. */
    private static final Pattern CODED = Pattern.compile("/[A-Z]{4}/");
    private static final Pattern CODED_REFERENCE = Pattern.compile("/EREF/([^/]+)");
    private static final Pattern CODED_NAME = Pattern.compile("/(?:NAME/|NAAM:)([^/]+)");

    @Override
    public String format() {
        return "MT940";
    }

    @Override
    public void parse(BufferedInputStream input, StatementSink sink) throws IOException {
        var reader = TextReader.open(input);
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
        state.requireClosed(number);
    }

    private static final class State {
        private final StatementSink sink;
        private String currency;
        private ParsedRow movement;    // held back until its :86: is read
        private String party;          // name in the :61: of the movement
        private boolean open;          // between the opening and the closing balance
        private BigDecimal pageEnd;    // :62M:, another page follows
        private boolean interimReport; // MT942

        private State(StatementSink sink) {
            this.sink = sink;
        }

        private void accept(int line, String tag, String value) {
            if (tag == null) {
                return;
            }
            if (movement != null && tag.equals("86")) {
                movement = withInformation(value);
                return;
            }
            if (movement != null && tag.equals("NS")) {
                movement = withNonSwiftInformation(value);
                return;
            }
            finish();
            switch (tag) {
                case "20" -> requireClosed(line);
                case "13D", "34F", "942" -> interimReport = true;
                case "60F" -> open(line, value);
                case "60M" -> {
                    BigDecimal before = pageEnd;
                    BigDecimal balance = open(line, value);
                    if (before != null && before.compareTo(balance) != 0) {
                        throw new StatementFormatException(line, ("A page is missing: the one before ends with %s, "
                                + "but this one starts with %s").formatted(before.toPlainString(), balance.toPlainString()));
                    }
                }
                case "61" -> movement = movement(line, value);
                case "62F" -> close(line, value);
                case "62M" -> pageEnd = close(line, value);
                default -> { }
            }
        }

        private BigDecimal open(int line, String value) {
            requireClosed(line);
            BigDecimal balance = balance(line, value);
            sink.opening(balance);
            open = true;
            pageEnd = null;
            return balance;
        }

        private BigDecimal close(int line, String value) {
            if (!open) {
                throw new StatementFormatException(line, "Closing balance without an opening balance");
            }
            BigDecimal balance = balance(line, value);
            sink.closing(balance);
            open = false;
            return balance;
        }

        private void requireClosed(int line) {
            if (open) {
                throw new StatementFormatException(line,
                        "The statement has no closing balance (:62F:). The file may be incomplete");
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
            if (!m.matches() || m.group(3) == null && currency == null) {
                throw new StatementFormatException(line, "Invalid balance '" + value.strip() + "'");
            }
            if (m.group(3) != null) {
                currency = m.group(3);
            }
            BigDecimal amount = amount(line, m.group(4));
            return m.group(1).equals("D") ? amount.negate() : amount;
        }

        private ParsedRow movement(int line, String value) {
            if (!open) {
                throw new StatementFormatException(line, interimReport
                        ? "This is an interim report (MT942). Only statements (MT940) are supported"
                        : "Movement before the opening balance");
            }
            String[] lines = value.split("\n", 2);
            Matcher m = MOVEMENT.matcher(lines[0].strip());
            if (!m.matches()) {
                throw new StatementFormatException(line, "Invalid :61: field '" + lines[0] + "'");
            }
            // RC reverses a credit, so it takes money out
            boolean debit = m.group("mark").equals("D") || m.group("mark").equals("RC");
            BigDecimal amount = amount(line, m.group("amount"));
            String owner = m.group("owner");
            party = null;
            if (owner.length() > OWNER_REFERENCE) { // Rabobank writes the name behind the reference
                party = blankToNull(owner.substring(OWNER_REFERENCE));
                owner = owner.substring(0, OWNER_REFERENCE);
            }
            owner = owner.strip();
            String bank = m.group("bank") == null ? "" : m.group("bank").strip();
            String bankReference = NO_REFERENCE.matcher(bank).matches() ? null : bank;

            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("tag61", value);
            raw.put("type", m.group("type"));
            raw.put("ownerReference", owner);
            raw.put("bankReference", bank);
            return new ParsedRow(line, null, NO_REFERENCE.matcher(owner).matches() ? bankReference : owner,
                    debit ? amount.negate() : amount, currency, date(line, m.group("date")),
                    party, lines.length > 1 ? blankToNull(lines[1]) : null, raw);
        }

        /** Rabobank repeats :86: for every line of the text. */
        private ParsedRow withInformation(String information) {
            Map<String, Object> raw = new LinkedHashMap<>(movement.raw());
            raw.merge("tag86", information, (before, more) -> before + "\n" + more);
            String text = unwrap((String) raw.get("tag86"));
            if (text.isEmpty()) {
                return with(movement.reference(), movement.counterparty(), movement.description(), raw);
            }
            String inText = NO_REFERENCE.matcher((String) raw.get("ownerReference")).matches() ? reference(text) : null;
            return with(inText != null ? inText : movement.reference(),
                    party != null ? party : counterparty(text), description(text), raw);
        }

        /** :NS: has numbered lines: 01 to 14 are the text, 15 and 16 the name of the other party. */
        private ParsedRow withNonSwiftInformation(String information) {
            Map<String, Object> raw = new LinkedHashMap<>(movement.raw());
            raw.put("tagNS", information);
            StringBuilder text = new StringBuilder();
            StringBuilder name = new StringBuilder();
            for (String line : information.split("\n")) {
                if (line.matches("(0[1-9]|1[0-4]).*")) {
                    text.append(line.substring(2)).append(' ');
                } else if (line.matches("1[56].*")) {
                    name.append(line.substring(2));
                }
            }
            return with(movement.reference(), blankToNull(name.toString()), blankToNull(text.toString()), raw);
        }

        private ParsedRow with(String reference, String counterparty, String description, Map<String, Object> raw) {
            return new ParsedRow(movement.line(), null, reference, movement.amount(), movement.currency(),
                    movement.date(), counterparty, description, raw);
        }

        /** A full line is a text that goes on, a shorter one ends with a word. */
        private static String unwrap(String text) {
            if (STRUCTURED.matcher(text).matches() || CODED.matcher(text).lookingAt()) {
                return text.replace("\n", "").strip(); // cut anywhere to fit the line
            }
            StringBuilder result = new StringBuilder();
            for (String line : text.split("\n")) {
                // Some banks count the four characters of ":86:" as part of the first line
                boolean full = line.length() >= TEXT_LINE || result.isEmpty() && line.length() == TEXT_LINE - 4;
                result.append(line).append(full ? "" : " ");
            }
            return result.toString().strip();
        }

        /** The reference of the payer (EREF), otherwise that of the customer (KREF). */
        private static String reference(String text) {
            Matcher coded = CODED_REFERENCE.matcher(text);
            if (coded.find()) {
                return blankToNull(coded.group(1));
            }
            String purpose = subfields(text, PURPOSE);
            Map<String, String> references = new LinkedHashMap<>();
            SEPA_REFERENCE.matcher(purpose).results()
                    .filter(found -> !found.group(2).isBlank() && !found.group(2).strip().equals("NOTPROVIDED"))
                    .forEach(found -> references.putIfAbsent(found.group(1), found.group(2).strip()));
            return references.getOrDefault("EREF", references.get("KREF"));
        }

        /**
         * There is no standard for :86:. Known are the /NAME/ code word (Netherlands and others)
         * and the subfields ?32 and ?33 (Germany); otherwise the text itself is used.
         */
        private static String counterparty(String text) {
            Matcher name = CODED_NAME.matcher(text);
            if (name.find()) {
                return blankToNull(name.group(1));
            }
            if (STRUCTURED.matcher(text).matches()) {
                return blankToNull(subfields(text, "3[23]"));
            }
            return text.substring(0, Math.min(text.length(), 100));
        }

        /** Without the numbers of the parts, which would stick to the references. */
        private static String description(String text) {
            if (!STRUCTURED.matcher(text).matches()) {
                return text;
            }
            String purpose = subfields(text, PURPOSE).strip();
            String bookingText = subfields(text, "00").strip();
            return blankToNull(purpose.isEmpty() ? bookingText : purpose);
        }

        /** @return the parts with these numbers joined, or an empty text */
        private static String subfields(String text, String numbers) {
            Matcher structured = STRUCTURED.matcher(text);
            if (!structured.matches()) {
                return "";
            }
            String mark = Pattern.quote(structured.group(1));
            return Arrays.stream(text.split(mark + "(?=\\d{2})")).skip(1)
                    .filter(field -> field.substring(0, 2).matches(numbers))
                    .map(field -> field.substring(2)).collect(Collectors.joining());
        }

        private static String blankToNull(String text) {
            return text.isBlank() ? null : text.strip();
        }

        private static BigDecimal amount(int line, String value) {
            if (!value.matches("\\d+(,\\d*)?")) {
                throw new StatementFormatException(line, "Invalid amount '" + value + "'");
            }
            return new BigDecimal(value.endsWith(",") ? value.replace(",", "") : value.replace(',', '.'));
        }

        /** Banks that count 30 days for every month write February 30th as value date. */
        private static LocalDate date(int line, String value) {
            try {
                YearMonth month = YearMonth.parse(value.substring(0, 4), MONTH);
                int day = Integer.parseInt(value.substring(4));
                boolean bankersMonth = month.getMonthValue() == 2 && day <= 30;
                return month.atDay(bankersMonth ? Math.min(day, month.lengthOfMonth()) : day);
            } catch (DateTimeException e) {
                throw new StatementFormatException(line, "Invalid date '" + value + "'");
            }
        }
    }
}
