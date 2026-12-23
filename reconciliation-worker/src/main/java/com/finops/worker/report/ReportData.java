package com.finops.worker.report;

import com.finops.worker.matching.BreakReason;
import com.finops.worker.matching.MatchRule;
import com.finops.worker.matching.Side;
import com.finops.worker.service.RunQueries;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Content of a reconciliation report, without the lists of open items and matches, which can be very long. */
public record ReportData(
        RunQueries.RunView run,
        String createdBy,
        String signedOffBy,
        List<RunQueries.StatementView> statements,
        List<RuleLine> rules,
        List<AgeLine> ages
) {
    /** Matches found by one rule. */
    public record RuleLine(MatchRule rule, String currency, int groups, int transactions, BigDecimal difference) {
    }

    /** Open items of one side, currency and age. */
    public record AgeLine(Side side, String currency, String age, int items, BigDecimal amount) {
    }

    public record OpenItem(Side side, LocalDate date, int ageDays, String reference, String counterparty,
                           BigDecimal amount, String currency, BreakReason reason, String assignee) {
    }

    public record MatchLine(UUID groupId, MatchRule rule, String status, Side side, LocalDate date, String reference,
                            String counterparty, BigDecimal amount, String currency, BigDecimal residual,
                            String decidedBy) {
    }
}
