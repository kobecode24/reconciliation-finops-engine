package com.finops.worker.report;

import com.finops.worker.service.RunQueries;
import com.finops.worker.service.UserDirectory;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Reports of a run as PDF and Excel. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReportService {

    private final RunQueries queries;
    private final UserDirectory users;
    private final JdbcClient jdbc;

    public byte[] pdf(UUID runId) {
        return new PdfReport().create(load(runId));
    }

    public byte[] xlsx(UUID runId) {
        return ExcelReport.create(load(runId));
    }

    private ReportData load(UUID runId) {
        RunQueries.RunView run = queries.run(runId);
        // The age counts from the end of the period, or from today for a run without one
        String openItems = """
                FROM breaks b JOIN transactions t ON t.row_id = b.transaction_id
                JOIN reconciliation_runs r ON r.id = b.run_id
                LEFT JOIN users u ON u.id = b.assignee
                CROSS JOIN LATERAL (SELECT greatest(coalesce(r.period_to, current_date) - t.transaction_date, 0) AS days) a
                WHERE b.run_id = :run AND b.status = 'OPEN'
                """;
        return new ReportData(run, users.nameOf(run.createdBy()),
                run.signedOffBy() == null ? null : users.nameOf(run.signedOffBy()),
                queries.statements(runId),
                jdbc.sql("""
                                SELECT g.rule, g.currency, count(DISTINCT g.id) AS groups, count(*) AS transactions,
                                       (SELECT sum(x.residual) FROM match_groups x WHERE x.run_id = :run AND x.rule = g.rule
                                          AND x.currency = g.currency AND x.status IN ('CONFIRMED', 'UNMATCH_PROPOSED')) AS difference
                                FROM match_groups g JOIN match_group_members m ON m.group_id = g.id
                                WHERE g.run_id = :run AND g.status IN ('CONFIRMED', 'UNMATCH_PROPOSED')
                                GROUP BY g.rule, g.currency ORDER BY g.rule, g.currency""")
                        .param("run", runId).query(ReportData.RuleLine.class).list(),
                jdbc.sql("""
                                SELECT t.side, t.currency, CASE WHEN a.days <= 7 THEN '0-7 days' WHEN a.days <= 30 THEN '8-30 days'
                                       WHEN a.days <= 90 THEN '31-90 days' ELSE 'over 90 days' END AS age,
                                       count(*) AS items, sum(t.amount) AS amount
                                """ + openItems + " GROUP BY t.side, t.currency, 3 ORDER BY t.side, t.currency, min(a.days)")
                        .param("run", runId).query(ReportData.AgeLine.class).list(),
                jdbc.sql("""
                                SELECT t.side, t.transaction_date AS date, a.days AS age_days, t.transaction_ref AS reference,
                                       t.counterparty, t.amount, t.currency, b.reason, coalesce(u.name, b.assignee) AS assignee
                                """ + openItems + " ORDER BY t.side, a.days DESC, abs(t.amount) DESC, t.row_id")
                        .param("run", runId).query(ReportData.OpenItem.class).list(),
                jdbc.sql("""
                                SELECT g.id AS group_id, g.rule, g.status, t.side, t.transaction_date AS date,
                                       t.transaction_ref AS reference, t.counterparty, t.amount, t.currency, g.residual,
                                       coalesce(u.name, g.decided_by) AS decided_by
                                FROM match_groups g JOIN match_group_members m ON m.group_id = g.id
                                JOIN transactions t ON t.row_id = m.transaction_id LEFT JOIN users u ON u.id = g.decided_by
                                WHERE g.run_id = :run AND g.status IN ('CONFIRMED', 'UNMATCH_PROPOSED')
                                ORDER BY g.created_at, g.id, t.side, t.transaction_date, t.row_id""")
                        .param("run", runId).query(ReportData.MatchLine.class).list());
    }
}
