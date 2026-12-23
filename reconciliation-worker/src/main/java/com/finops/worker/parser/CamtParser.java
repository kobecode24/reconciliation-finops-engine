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
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;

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
        private final XMLStreamReader xml;
        private final StatementSink sink;
        private final Deque<String> path = new ArrayDeque<>(); // innermost element first
        private BigDecimal closing;
        private boolean opened;

        private Reader(XMLStreamReader xml, StatementSink sink) {
            this.xml = xml;
            this.sink = sink;
        }

        private void read() throws XMLStreamException {
            boolean found = false;
            while (xml.hasNext()) {
                switch (xml.next()) {
                    case XMLStreamConstants.START_ELEMENT -> {
                        switch (xml.getLocalName()) {
                            case "Stmt", "Rpt", "Ntfctn" -> {
                                found = true;
                                closing = null;
                                opened = false;
                            }
                            case "Bal" -> balance(fields());
                            case "Ntry" -> entry(xml.getLocation().getLineNumber(), fields());
                            default -> { }
                        }
                    }
                    case XMLStreamConstants.END_ELEMENT -> {
                        // The closing balance stands before the entries, but belongs after them
                        if (xml.getLocalName().equals("Stmt") && closing != null && opened) {
                            sink.closing(closing);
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
         * {@code NtryDtls/TxDtls/Refs/EndToEndId}. The full path keeps the amount of an entry
         * apart from the amounts of its details. The first value of a repeated element wins,
         * except for free text, which is joined.
         */
        private Map<String, String> fields() throws XMLStreamException {
            Map<String, String> fields = new LinkedHashMap<>();
            path.clear();
            StringBuilder text = new StringBuilder();
            while (true) {
                switch (xml.next()) {
                    case XMLStreamConstants.START_ELEMENT -> {
                        path.push(xml.getLocalName());
                        text.setLength(0);
                        String currency = xml.getAttributeValue(null, "Ccy");
                        if (currency != null) {
                            fields.putIfAbsent(currentPath() + "@Ccy", currency);
                        }
                    }
                    case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> text.append(xml.getText());
                    case XMLStreamConstants.END_ELEMENT -> {
                        if (path.isEmpty()) {
                            return fields;
                        }
                        String value = text.toString().strip();
                        if (!value.isEmpty()) {
                            if (path.peek().equals("Ustrd")) {
                                fields.merge(currentPath(), value, (a, b) -> a + " " + b);
                            } else {
                                fields.putIfAbsent(currentPath(), value);
                            }
                        }
                        text.setLength(0);
                        path.pop();
                    }
                    default -> { }
                }
            }
        }

        private String currentPath() {
            return String.join("/", path.reversed());
        }

        private void balance(Map<String, String> fields) {
            String type = fields.getOrDefault("Tp/CdOrPrtry/Cd", "");
            switch (type) {
                case "OPBD", "PRCD" -> { // PRCD: closing balance of the statement before
                    if (!opened) {
                        sink.opening(amount(fields));
                        opened = true;
                    }
                }
                case "CLBD" -> closing = amount(fields);
                default -> { }
            }
        }

        private void entry(int line, Map<String, String> fields) {
            // Since version .08 the status is a code inside Sts
            String status = first(fields, "Sts", "Sts/Cd");
            if (status != null && !status.equals("BOOK")) {
                return; // pending or information only: not booked yet
            }
            BigDecimal amount = amount(fields);
            boolean credit = amount.signum() >= 0;
            String details = "NtryDtls/TxDtls/";
            String party = details + (credit ? "RltdPties/Dbtr/" : "RltdPties/Cdtr/");

            String endToEnd = fields.get(details + "Refs/EndToEndId");
            if ("NOTPROVIDED".equals(endToEnd)) {
                endToEnd = null;
            }
            String reference = endToEnd != null ? endToEnd
                    : first(fields, "NtryRef", "AcctSvcrRef", details + "Refs/AcctSvcrRef");

            Map<String, Object> raw = new LinkedHashMap<>(fields);
            sink.row(new ParsedRow(line, null, reference, amount, fields.get("Amt@Ccy"), date(line, fields),
                    first(fields, party + "Nm", party + "Pty/Nm"), // Pty since version .08
                    first(fields, details + "RmtInf/Ustrd", "AddtlNtryInf"), raw));
        }

        private static BigDecimal amount(Map<String, String> fields) {
            String value = fields.get("Amt");
            String mark = fields.get("CdtDbtInd");
            try {
                BigDecimal amount = new BigDecimal(value);
                return switch (mark) {
                    case "CRDT" -> amount;
                    case "DBIT" -> amount.negate();
                    default -> throw new StatementFormatException("Invalid CdtDbtInd '" + mark + "'");
                };
            } catch (NumberFormatException | NullPointerException e) {
                throw new StatementFormatException("Invalid amount: Amt '" + value + "', CdtDbtInd '" + mark + "'");
            }
        }

        private static LocalDate date(int line, Map<String, String> fields) {
            String value = first(fields, "ValDt/Dt", "ValDt/DtTm", "BookgDt/Dt", "BookgDt/DtTm");
            try {
                return LocalDate.parse(value.substring(0, 10)); // DtTm starts with the date
            } catch (DateTimeException | NullPointerException | IndexOutOfBoundsException e) {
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
