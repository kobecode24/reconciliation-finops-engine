package com.finops.worker.report;

import com.finops.worker.service.RunQueries;
import com.finops.worker.service.UserDirectory;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/** Reports and exports. What can be long is read from the database and written piece by piece. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReportService {

    /** PostgreSQL sends this many rows at a time. Without it, it sends all of them. */
    private static final int FETCH_SIZE = 1_000;

    // The age counts from the end of the period, or from today for a run without one
    private static final String OPEN_ITEMS = """
            FROM breaks b JOIN transactions t ON t.row_id = b.transaction_id
            JOIN reconciliation_runs r ON r.id = b.run_id
            LEFT JOIN users u ON u.id = b.assignee
            CROSS JOIN LATERAL (SELECT greatest(coalesce(r.period_to, current_date) - t.transaction_date, 0) AS days) a
            WHERE b.run_id = :run AND b.status = 'OPEN'
            """;

    private static final String OPEN_ITEM_LINES = """
            SELECT t.side, t.transaction_date AS date, a.days AS age_days, t.transaction_ref AS reference,
                   t.counterparty, t.amount, t.currency, b.reason, coalesce(u.name, b.assignee) AS assignee
            """ + OPEN_ITEMS + " ORDER BY t.side, a.days DESC, abs(t.amount) DESC, t.row_id";

    private static final String MATCH_LINES = """
            SELECT g.id AS group_id, g.rule, g.status, t.side, t.transaction_date AS date,
                   t.transaction_ref AS reference, t.counterparty, t.amount, t.currency, g.residual,
                   coalesce(u.name, g.decided_by) AS decided_by
            FROM match_groups g JOIN match_group_members m ON m.group_id = g.id
            JOIN transactions t ON t.row_id = m.transaction_id LEFT JOIN users u ON u.id = g.decided_by
            WHERE g.run_id = :run AND g.status IN ('CONFIRMED', 'UNMATCH_PROPOSED')
            ORDER BY g.created_at, g.id, t.side, t.transaction_date, t.row_id""";

    private final RunQueries queries;
    private final UserDirectory users;
    private final JdbcClient jdbc;

    public byte[] pdf(UUID runId) {
        List<ReportData.OpenItem> openItems = jdbc.sql(OPEN_ITEM_LINES + " LIMIT " + PdfReport.MAX_OPEN_ITEMS)
                .param("run", runId).query(ReportData.OpenItem.class).list();
        return new PdfReport().create(load(runId), openItems);
    }

    public void xlsx(UUID runId, OutputStream out) throws IOException {
        try (Stream<ReportData.OpenItem> openItems = stream(OPEN_ITEM_LINES, runId, ReportData.OpenItem.class);
             Stream<ReportData.MatchLine> matches = stream(MATCH_LINES, runId, ReportData.MatchLine.class)) {
            ExcelReport.write(out, load(runId), openItems.iterator(), matches.iterator());
        }
    }

    public void csv(UUID batchId, OutputStream out) throws IOException {
        try (Stream<CsvExport.Row> rows = jdbc.sql("""
                        SELECT row_number, side, transaction_ref AS reference, amount, currency, transaction_date AS date,
                               counterparty, description, match_status
                        FROM transactions WHERE batch_id = :batch AND system_to = '9999-12-31T23:59:59Z'
                        ORDER BY row_number""")
                .withFetchSize(FETCH_SIZE).param("batch", batchId).query(CsvExport.Row.class).stream()) {
            Writer writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
            CsvExport.header(writer);
            for (Iterator<CsvExport.Row> i = rows.iterator(); i.hasNext(); ) {
                CsvExport.row(writer, i.next());
            }
            writer.flush();
        }
    }

    private <T> Stream<T> stream(String sql, UUID runId, Class<T> type) {
        return jdbc.sql(sql).withFetchSize(FETCH_SIZE).param("run", runId).query(type).stream();
    }

    private ReportData load(UUID runId) {
        RunQueries.RunView run = queries.run(runId);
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
                                """ + OPEN_ITEMS + " GROUP BY t.side, t.currency, 3 ORDER BY t.side, t.currency, min(a.days)")
                        .param("run", runId).query(ReportData.AgeLine.class).list());
    }
}
