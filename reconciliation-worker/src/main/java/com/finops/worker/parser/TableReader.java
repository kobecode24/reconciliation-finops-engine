package com.finops.worker.parser;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads rows of a table (CSV or Excel) by the names in its header line. The order of the columns
 * does not matter and usual names of other systems are understood.
 */
final class TableReader {

    /** English names first, then those that banks use in their exports. The order decides if several are there. */
    private static final Map<String, List<String>> COLUMNS = Map.of(
            "source", List.of("source_type", "source", "side"),
            "reference", List.of("transaction_ref", "reference", "ref", "invoice", "invoice_number", "document_number",
                    "transaction_reference_number", "kundenreferenz_end_to_end_", "kundenreferenz", "referenz",
                    "transactiereferentie", "referentie", "numero_de_reference", "referencia", "riferimento",
                    "numer_referencyjny"),
            "amount", List.of("amount", "value", "betrag", "betrag_eur_", "umsatz", "buchungsbetrag", "bedrag", "bedrag_eur_",
                    "montant", "importe", "importo", "valor", "kwota_operacji", "kwota"),
            "debit", List.of("debit", "paid_out", "withdrawal", "money_out", "debit_amount", "soll", "debet", "af", "cargo", "dare",
                    "debito"),
            "credit", List.of("credit", "paid_in", "deposit", "money_in", "credit_amount", "haben", "bij", "abono", "avere",
                    "credito"),
            "currency", List.of("currency", "ccy", "currency_code", "wahrung", "waehrung", "buchungswahrung", "munt", "devise",
                    "moneda", "divisa", "moeda", "waluta"),
            "date", List.of("transaction_date", "date", "value_date", "booking_date", "posting_date", "date_processed", "created",
                    "buchungstag", "buchungsdatum", "datum", "datum_verrekening", "date_operation", "date_comptable", "fecha", "data",
                    "data_contabile", "data_ksiegowania"),
            "counterparty", List.of("counterparty", "name", "vendor", "customer", "payee", "counteraccount_name",
                    "beguenstigter_zahlungspflichtiger", "auftraggeber_empfanger", "empfanger", "naam_tegenpartij", "naam",
                    "contrepartie", "beneficiario", "nadawca_odbiorca"),
            "description", List.of("description", "memo", "details", "text", "verwendungszweck", "buchungstext",
                    "transaktionsbeschreibung", "omschrijving", "omschrijving_1", "libelle", "concepto", "descrizione",
                    "descricao", "historico", "tytulem"));

    /**
     * Some banks write all amounts without a sign and say in a column of its own where the money went, for
     * example ING in the Netherlands with "Af" and "Bij". Ignoring it would turn payments into receipts.
     */
    private static final List<String> DIRECTION = List.of("af_bij", "bij_af", "debit_credit", "credit_debit", "dr_cr", "cr_dr", "d_c", "c_d",
            "debit_credit_indicator", "credit_debit_indicator", "soll_haben", "soll_haben_kennzeichen", "s_h");
    private static final Set<String> OUT = Set.of("af", "d", "dr", "dbit", "debit", "debet", "s", "soll");
    private static final Set<String> IN = Set.of("bij", "c", "cr", "crdt", "credit", "h", "haben");

    /** How many lines with the name of the bank or the account may stand before the header. */
    static final int MAX_LINES_BEFORE_HEADER = 20;

    private final String[] header;
    private final Map<String, Integer> indexes = new HashMap<>();
    private final StatementSink sink;
    /** Rows with a date like 03/04/2026 wait until another date shows which number is the day. */
    private final List<Waiting> waiting = new ArrayList<>();
    private DateParser.Order order;

    private record Waiting(int line, String[] values) {
    }

    TableReader(String[] header, StatementSink sink) {
        this.header = header;
        this.sink = sink;
        List<String> names = Arrays.stream(header).map(TableReader::normalize).toList();
        COLUMNS.forEach((column, aliases) -> aliases.stream()
                .map(names::indexOf)
                .filter(index -> index >= 0)
                .findFirst()
                .ifPresent(index -> indexes.put(column, index)));
        DIRECTION.stream().map(names::indexOf).filter(index -> index >= 0).findFirst()
                .ifPresent(index -> indexes.put("direction", index));
        boolean hasAmount = indexes.containsKey("amount")
                || indexes.containsKey("debit") && indexes.containsKey("credit");
        if (!hasAmount || !indexes.containsKey("date")) {
            throw new StatementFormatException(1, "The header must name the columns 'amount' (or 'debit' and "
                    + "'credit') and 'transaction_date'. Found: " + String.join(", ", names));
        }
    }

    void read(int line, String[] values) {
        if (Arrays.stream(values).allMatch(value -> value == null || value.isBlank())) {
            return;
        }
        if (order == null && value(values, "date") != null) {
            order = DateParser.order(value(values, "date"));
        }
        if (order == null && (!waiting.isEmpty() || isAmbiguous(values))) {
            waiting.add(new Waiting(line, values));
            return;
        }
        finish();
        sink.row(row(line, values));
    }

    /** Has to be called after the last row. */
    void finish() {
        waiting.forEach(row -> sink.row(row(row.line(), row.values())));
        waiting.clear();
    }

    private boolean isAmbiguous(String[] values) {
        try {
            String date = value(values, "date");
            if (date != null) {
                DateParser.parse(date, null);
            }
            return false;
        } catch (DateParser.AmbiguousDateException e) {
            return true;
        } catch (IllegalArgumentException e) {
            return false; // reported when the row is read
        }
    }

    private ParsedRow row(int line, String[] values) {
        Map<String, Object> raw = new LinkedHashMap<>();
        for (int i = 0; i < Math.min(header.length, values.length); i++) {
            raw.put(header[i] == null ? "column_" + (i + 1) : header[i], values[i]);
        }
        try {
            return new ParsedRow(line, value(values, "source"), value(values, "reference"), amount(values),
                    currency(values), date(values), value(values, "counterparty"), value(values, "description"), raw);
        } catch (IllegalArgumentException e) {
            throw new StatementFormatException(line, e.getMessage());
        }
    }

    int dateColumn() {
        return indexes.get("date");
    }

    private BigDecimal amount(String[] values) {
        if (indexes.containsKey("amount")) {
            BigDecimal amount = required(values, "amount");
            // Some write the sign as well
            return isOut(values) && amount.signum() > 0 ? amount.negate() : amount;
        }
        BigDecimal credit = optional(values, "credit");
        BigDecimal debit = optional(values, "debit");
        if (credit == null && debit == null) {
            throw new IllegalArgumentException("Both 'debit' and 'credit' are empty");
        }
        // Some systems write debits with a minus, some without
        return (credit == null ? BigDecimal.ZERO : credit)
                .subtract(debit == null ? BigDecimal.ZERO : debit.abs());
    }

    private boolean isOut(String[] values) {
        if (!indexes.containsKey("direction")) {
            return false;
        }
        String direction = value(values, "direction");
        String word = direction == null ? "" : direction.toLowerCase(Locale.ROOT);
        if (!OUT.contains(word) && !IN.contains(word)) {
            throw new IllegalArgumentException("The column '%s' should say debit or credit, but has '%s'"
                    .formatted(header[indexes.get("direction")], word));
        }
        return OUT.contains(word);
    }

    private BigDecimal required(String[] values, String column) {
        BigDecimal amount = optional(values, column);
        if (amount == null) {
            throw new IllegalArgumentException("The column '" + column + "' is empty");
        }
        return amount;
    }

    private BigDecimal optional(String[] values, String column) {
        String value = value(values, column);
        return value == null ? null : AmountParser.parse(value);
    }

    private LocalDate date(String[] values) {
        String value = value(values, "date");
        if (value == null) {
            throw new IllegalArgumentException("The date is empty");
        }
        return DateParser.parse(value, order);
    }

    private String currency(String[] values) {
        String value = value(values, "currency");
        if (value == null) {
            return null;
        }
        String code = value.toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("Invalid currency '" + value + "'");
        }
        return code;
    }

    private String value(String[] values, String column) {
        Integer index = indexes.get(column);
        if (index == null || index >= values.length || values[index] == null || values[index].isBlank()) {
            return null;
        }
        return values[index].strip();
    }

    private static String normalize(String name) {
        String plain = name == null ? "" : Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "").replace('ł', 'l');
        return plain.strip().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
    }
}
