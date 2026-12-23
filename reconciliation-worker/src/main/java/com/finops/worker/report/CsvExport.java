package com.finops.worker.report;

import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.matching.Side;

import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.time.LocalDate;

/** The rows of a file as CSV. */
final class CsvExport {

    private CsvExport() {
    }

    record Row(int rowNumber, Side side, String reference, BigDecimal amount, String currency, LocalDate date,
               String counterparty, String description, MatchStatus matchStatus) {
    }

    static void header(Writer out) throws IOException {
        out.write("row,side,reference,amount,currency,date,counterparty,description,match_status\n");
    }

    static void row(Writer out, Row row) throws IOException {
        out.write(String.join(",", String.valueOf(row.rowNumber()), row.side().name(), text(row.reference()),
                row.amount().toPlainString(), row.currency(), row.date().toString(), text(row.counterparty()),
                text(row.description()), row.matchStatus().name()));
        out.write('\n');
    }

    /**
     * Quotes a text from an uploaded file. Excel would run a value like {@code =HYPERLINK(...)} as a
     * formula; the apostrophe makes it text.
     */
    private static String text(String value) {
        if (value == null) {
            return "";
        }
        String safe = value.matches("(?s)^[=+\\-@\\t\\r].*") ? "'" + value : value;
        return safe.matches("(?s).*[\",\\n\\r].*") ? '"' + safe.replace("\"", "\"\"") + '"' : safe;
    }
}
