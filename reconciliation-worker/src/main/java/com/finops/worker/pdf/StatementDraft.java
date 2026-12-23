package com.finops.worker.pdf;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * What was read from a PDF. Unlike the other formats a PDF is made for the eye, so this is an
 * interpretation. It is used without a person only if {@link #isCertain()}.
 *
 * @param scanned the pages are pictures, so the text was recognized
 * @param doubts  what is wrong with the statement as a whole
 */
public record StatementDraft(BigDecimal openingBalance, BigDecimal closingBalance, List<Row> rows, int pages,
                             boolean scanned, List<String> doubts) {

    /**
     * @param date   null if it cannot be read, the same for the amount
     * @param doubt  why a person has to look at the row, or null
     */
    public record Row(int page, LocalDate date, String text, BigDecimal amount, String doubt) {
    }

    /** The balances prove that no row is missing and no amount is wrong. */
    public boolean isCertain() {
        return doubts.isEmpty() && rows.stream().allMatch(row -> row.doubt() == null);
    }
}
