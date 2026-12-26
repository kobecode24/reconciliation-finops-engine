package com.finops.worker.parser;

import org.springframework.stereotype.Component;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.BufferedInputStream;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * ISO 20022 bank to customer messages: camt.053 (statement), camt.052 (intraday report) and
 * camt.054 (notification). They share the entry structure in all versions from .02 to .13;
 * the differences are noted where they matter. Namespaces are ignored.
 */
@Component
public class CamtParser implements StatementParser {

    private static final XMLInputFactory XML = XMLInputFactory.newFactory();

    static {
        // No DTDs and external entities (XXE)
        XML.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        XML.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        // Otherwise a text with an &amp; arrives in several pieces
        XML.setProperty(XMLInputFactory.IS_COALESCING, true);
    }

    @Override
    public String format() {
        return "CAMT053";
    }

    @Override
    public void parse(BufferedInputStream input, StatementSink sink) {
        XMLStreamReader xml = null;
        try {
            xml = XML.createXMLStreamReader(input);
            new Reader(xml, sink).read();
        } catch (XMLStreamException e) {
            int line = e.getLocation() == null ? 0 : e.getLocation().getLineNumber();
            throw new StatementFormatException(line, "Not valid XML");
        } finally {
            if (xml != null) {
                try {
                    xml.close();
                } catch (XMLStreamException ignored) {
                    // nothing left to release
                }
            }
        }
    }

    private static final class Reader {
        private static final String DETAILS = "NtryDtls/TxDtls";
        /** Elements that can be repeated and are then joined. The first value of all others counts. */
        private static final Set<String> TEXTS = Set.of("Ustrd", "Nb");

        private final XMLStreamReader xml;
        private final StatementSink sink;
        private final Deque<String> path = new ArrayDeque<>(); // innermost element first
        private final Map<String, BigDecimal> balances = new LinkedHashMap<>();
        private BigDecimal closing;
        private boolean opened;
        private int entries;
        private Integer expectedEntries;
        private boolean paged; // the statement goes on in another message

        private Reader(XMLStreamReader xml, StatementSink sink) {
            this.xml = xml;
            this.sink = sink;
        }

        private void read() throws XMLStreamException {
            boolean found = false;
            while (xml.hasNext()) {
                switch (xml.next()) {
                    case XMLStreamConstants.START_ELEMENT -> {
                        int line = xml.getLocation().getLineNumber();
                        switch (xml.getLocalName()) {
                            case "Stmt", "Rpt", "Ntfctn" -> {
                                found = true;
                                balances.clear();
                                closing = null;
                                opened = false;
                                entries = 0;
                                expectedEntries = null;
                            }
                            case "PgNb" -> paged = !xml.getElementText().strip().matches("0*1");
                            case "LastPgInd" -> paged |= !xml.getElementText().strip().matches("true|1");
                            case "Bal" -> {
                                Map<String, String> fields = fields(new ArrayList<>());
                                balance(fields.getOrDefault("Tp/CdOrPrtry/Cd", ""), amount(fields));
                            }
                            case "TxsSummry" -> summary(line, fields(new ArrayList<>()));
                            case "Ntry" -> {
                                open();
                                entries++;
                                List<Map<String, String>> details = new ArrayList<>();
                                entry(line, fields(details), details);
                            }
                            default -> { }
                        }
                    }
                    case XMLStreamConstants.END_ELEMENT -> {
                        switch (xml.getLocalName()) {
                            case "Stmt", "Rpt", "Ntfctn" -> end(xml.getLocalName().equals("Stmt"));
                            default -> { }
                        }
                    }
                    default -> { }
                }
            }
            if (!found) {
                throw new StatementFormatException("The XML file is not a camt.052, camt.053 or camt.054 message");
            }
        }

        /**
         * Reads the current element into a map from path to text, for example
         * {@code BookgDt/Dt}. The full path keeps the amount of an entry apart from the others.
         *
         * @param details receives a map of its own for each transaction of the entry
         */
        private Map<String, String> fields(List<Map<String, String>> details) throws XMLStreamException {
            Map<String, String> fields = new LinkedHashMap<>();
            path.clear();
            StringBuilder text = new StringBuilder();
            while (true) {
                switch (xml.next()) {
                    case XMLStreamConstants.START_ELEMENT -> {
                        path.push(xml.getLocalName());
                        text.setLength(0);
                        if (path.size() == 2 && currentPath().equals(DETAILS)) {
                            details.add(new LinkedHashMap<>());
                        }
                        String currency = xml.getAttributeValue(null, "Ccy");
                        if (currency != null) {
                            put(fields, details, "@Ccy", currency);
                        }
                    }
                    case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> text.append(xml.getText());
                    case XMLStreamConstants.END_ELEMENT -> {
                        if (path.isEmpty()) {
                            return fields;
                        }
                        String value = text.toString().strip();
                        if (!value.isEmpty()) {
                            put(fields, details, "", value);
                        }
                        text.setLength(0);
                        path.pop();
                    }
                    default -> { }
                }
            }
        }

        private void put(Map<String, String> fields, List<Map<String, String>> details, String suffix, String value) {
            String key = currentPath() + suffix;
            Map<String, String> target = fields;
            if (key.startsWith(DETAILS + "/")) {
                target = details.getLast();
                key = key.substring(DETAILS.length() + 1);
            }
            if (TEXTS.contains(path.peek())) {
                target.merge(key, value, (a, b) -> a + " " + b);
            } else {
                target.putIfAbsent(key, value);
            }
        }

        private String currentPath() {
            return String.join("/", path.reversed());
        }

        /** An intermediate balance (ITBD) takes the place of the other two between the pages of a statement. */
        private void balance(String type, BigDecimal amount) {
            boolean another = type.equals("ITBD") && balances.containsKey("ITBD");
            balances.putIfAbsent(another ? "ITBD 2" : type, amount);
        }

        /** The balances stand before the entries, but the closing one belongs after them. */
        private void open() {
            if (opened) {
                return;
            }
            opened = true;
            // PRCD is the closing balance of the statement before
            BigDecimal opening = Stream.of("OPBD", "PRCD", "ITBD").map(balances::get)
                    .filter(Objects::nonNull).findFirst().orElse(null);
            boolean pageStart = !balances.containsKey("OPBD") && !balances.containsKey("PRCD");
            closing = Stream.of("CLBD", pageStart ? "ITBD 2" : "ITBD").map(balances::get)
                    .filter(Objects::nonNull).findFirst().orElse(null);
            if (opening != null) {
                sink.opening(opening);
            }
            closing = opening == null ? null : closing;
        }

        private void end(boolean statement) {
            open();
            if (expectedEntries != null && !paged && expectedEntries != entries) {
                throw new StatementFormatException("The statement should have %d entries, but has %d. Entries are missing"
                        .formatted(expectedEntries, entries));
            }
            if (!statement) {
                return; // reports during the day do not have to add up
            }
            if (closing != null) {
                sink.closing(closing);
            } else if (Stream.of("OPBD", "PRCD", "CLBD").anyMatch(balances::containsKey)) {
                throw new StatementFormatException("The statement has only one of opening and closing balance");
            }
        }

        private void summary(int line, Map<String, String> fields) {
            String number = fields.get("TtlNtries/NbOfNtries");
            if (number != null) {
                try {
                    expectedEntries = Integer.valueOf(number);
                } catch (NumberFormatException e) {
                    throw new StatementFormatException(line, "Invalid number of entries '" + number + "'");
                }
            }
        }

        private void entry(int line, Map<String, String> fields, List<Map<String, String>> details) {
            // Since version .08 the status is a code inside Sts
            String status = first(fields, "Sts", "Sts/Cd");
            if (status != null && !status.equals("BOOK")) {
                return; // pending or information only: not booked yet
            }
            BigDecimal amount = amount(fields);
            if (details.size() < 2) {
                sink.row(row(line, fields, details.isEmpty() ? Map.of() : details.getFirst(), amount));
                return;
            }
            // One booking for many payments. Each of them has its own reference and name, so they are
            // rows of their own, but only if the file has all of them.
            List<BigDecimal> amounts = details.stream().map(detail -> amount(fields, detail)).toList();
            if (!amounts.contains(null) && amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(amount) == 0) {
                for (int i = 0; i < details.size(); i++) {
                    sink.row(row(line, fields, details.get(i), amounts.get(i)));
                }
            } else {
                sink.row(row(line, fields, texts(details), amount));
            }
        }

        /** What the transactions of an entry say together: their texts, but no reference or name of a single one. */
        private static Map<String, String> texts(List<Map<String, String>> details) {
            Map<String, String> texts = new LinkedHashMap<>();
            details.forEach(detail -> detail.forEach((path, value) -> {
                if (path.startsWith("RmtInf/")) {
                    texts.merge(path.equals("RmtInf/Strd/CdtrRefInf/Ref") ? "RmtInf/Ustrd" : path, value, (a, b) -> a + " " + b);
                }
            }));
            return texts;
        }

        private static ParsedRow row(int line, Map<String, String> entry, Map<String, String> detail, BigDecimal amount) {
            boolean credit = amount.signum() >= 0;
            // In a payment that comes back, the parties are still those of the first one
            boolean back = "true".equals(entry.get("RvslInd")) || detail.keySet().stream().anyMatch(path -> path.startsWith("RtrInf/"));
            String party = credit == back ? "RltdPties/Cdtr" : "RltdPties/Dbtr";

            String endToEnd = detail.get("Refs/EndToEndId");
            if ("NOTPROVIDED".equals(endToEnd)) {
                endToEnd = null;
            }
            // Who pays writes the invoice's reference; the end-to-end reference is their own
            String invoice = detail.get("RmtInf/Strd/CdtrRefInf/Ref");
            String reference = credit && invoice != null ? invoice : endToEnd != null ? endToEnd : invoice;
            if (reference == null) {
                reference = first(entry, "NtryRef", "AcctSvcrRef");
            }
            if (reference == null) {
                reference = detail.get("Refs/AcctSvcrRef");
            }
            String text = Stream.of("RmtInf/Ustrd", "RmtInf/Strd/CdtrRefInf/Ref", "RmtInf/Strd/RfrdDocInf/Nb")
                    .map(detail::get).filter(Objects::nonNull).collect(Collectors.joining(" "));

            Map<String, Object> raw = new LinkedHashMap<>(entry);
            detail.forEach((path, value) -> raw.put(DETAILS + "/" + path, value));
            return new ParsedRow(line, null, reference, amount, entry.get("Amt@Ccy"), date(line, entry),
                    first(detail, party + "/Nm", party + "/Pty/Nm"), // Pty since version .08
                    text.isEmpty() ? entry.get("AddtlNtryInf") : text, raw);
        }

        private static BigDecimal amount(Map<String, String> fields) {
            return amount(fields.get("Amt"), fields.get("CdtDbtInd"));
        }

        /** @return the amount of a transaction in the currency of its entry, or null if it does not say */
        private static BigDecimal amount(Map<String, String> entry, Map<String, String> detail) {
            for (String path : List.of("Amt", "AmtDtls/TxAmt/Amt")) {
                if (detail.get(path) != null && Objects.equals(detail.get(path + "@Ccy"), entry.get("Amt@Ccy"))) {
                    return amount(detail.get(path), detail.getOrDefault("CdtDbtInd", entry.get("CdtDbtInd")));
                }
            }
            return null;
        }

        private static BigDecimal amount(String value, String mark) {
            if (value == null || mark == null) {
                throw new StatementFormatException("Invalid amount: Amt '" + value + "', CdtDbtInd '" + mark + "'");
            }
            try {
                BigDecimal amount = new BigDecimal(value);
                return switch (mark) {
                    case "CRDT" -> amount;
                    case "DBIT" -> amount.negate();
                    default -> throw new StatementFormatException("Invalid CdtDbtInd '" + mark + "'");
                };
            } catch (NumberFormatException e) {
                throw new StatementFormatException("Invalid amount: Amt '" + value + "', CdtDbtInd '" + mark + "'");
            }
        }

        private static LocalDate date(int line, Map<String, String> fields) {
            String value = first(fields, "ValDt/Dt", "ValDt/DtTm", "BookgDt/Dt", "BookgDt/DtTm");
            if (value == null) {
                throw new StatementFormatException(line, "Entry has no valid date");
            }
            try {
                return LocalDate.parse(value.substring(0, 10)); // DtTm starts with the date
            } catch (DateTimeException | IndexOutOfBoundsException e) {
                throw new StatementFormatException(line, "Entry has no valid date");
            }
        }

        private static String first(Map<String, String> fields, String... paths) {
            for (String path : paths) {
                if (fields.get(path) != null) {
                    return fields.get(path);
                }
            }
            return null;
        }
    }
}
