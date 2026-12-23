package com.finops.worker.parser;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads rows of a table (CSV or Excel) by the names in its header line. The order of the columns
 * does not matter and usual names of other systems are understood.
 */
final class TableReader {

    private static final Map<String, List<String>> COLUMNS = Map.of(
            "source", List.of("source_type", "source", "side"),
            "reference", List.of("transaction_ref", "reference", "ref", "invoice", "invoice_number", "document_number"),
            "amount", List.of("amount", "value"),
            "debit", List.of("debit", "paid_out", "withdrawal"),
            "credit", List.of("credit", "paid_in", "deposit"),
            "currency", List.of("currency", "ccy", "currency_code"),
            "date", List.of("transaction_date", "date", "value_date", "booking_date", "posting_date"),
            "counterparty", List.of("counterparty", "name", "vendor", "customer", "payee"),
            "description", List.of("description", "memo", "details", "text"));

    private final String[] header;
    private final Map<String, Integer> indexes = new HashMap<>();

    TableReader(String[] header) {
        this.header = header;
        List<String> names = Arrays.stream(header).map(TableReader::normalize).toList();
        COLUMNS.forEach((column, aliases) -> aliases.stream()
                .map(names::indexOf)
                .filter(index -> index >= 0)
                .findFirst()
                .ifPresent(index -> indexes.put(column, index)));
        boolean hasAmount = indexes.containsKey("amount")
                || indexes.containsKey("debit") && indexes.containsKey("credit");
        if (!hasAmount || !indexes.containsKey("date")) {
            throw new StatementFormatException(1, "The header must name the columns 'amount' (or 'debit' and "
                    + "'credit') and 'transaction_date'. Found: " + String.join(", ", names));
        }
    }

    ParsedRow read(int line, String[] values) {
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
            return required(values, "amount");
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
        return DateParser.parse(value);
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
        return name == null ? "" : name.strip().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
    }
}
