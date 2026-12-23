package com.finops.worker.report;

import com.finops.worker.service.RunQueries;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Iterator;

/**
 * The complete report with every match and open item, for further work in Excel. A run can have a
 * million of them, so the rows go straight to the browser instead of into the memory.
 */
final class ExcelReport {

    private static final int FLUSH_EVERY = 1_000;
    /** Excel cannot open a sheet with more rows. */
    static final int MAX_ROWS = 1_048_576;

    private ExcelReport() {
    }

    static void write(OutputStream out, ReportData data, Iterator<ReportData.OpenItem> openItems,
                      Iterator<ReportData.MatchLine> matchLines) throws IOException {
        try (Workbook workbook = new Workbook(out, "FinOps", "1.0")) {
            Worksheet summary = workbook.newWorksheet("Summary");
            summary(summary, data);
            summary.finish();

            Rows open = new Rows(workbook, "Open items", "Side", "Date", "Age (days)", "Reference", "Counterparty",
                    "Amount", "Currency", "Reason", "Assignee");
            while (openItems.hasNext()) {
                ReportData.OpenItem item = openItems.next();
                open.add(item.side().name(), item.date(), item.ageDays(), item.reference(), item.counterparty(),
                        item.amount(), item.currency(), item.reason().name(), item.assignee());
            }
            open.finish();

            Rows matches = new Rows(workbook, "Matches", "Match", "Rule", "Side", "Date", "Reference", "Counterparty",
                    "Amount", "Currency", "Difference", "Decided by");
            while (matchLines.hasNext()) {
                ReportData.MatchLine line = matchLines.next();
                matches.add(line.groupId().toString(), line.rule().name(), line.side().name(), line.date(),
                        line.reference(), line.counterparty(), line.amount(), line.currency(), line.residual(), line.decidedBy());
            }
            matches.finish();
        }
    }

    /** A long table, written in pieces. If a sheet is full it goes on in the next one. */
    private static final class Rows {
        private final Workbook workbook;
        private final String name;
        private final String[] header;
        private Worksheet sheet;
        private int sheets;
        private int row;

        Rows(Workbook workbook, String name, String... header) throws IOException {
            this.workbook = workbook;
            this.name = name;
            this.header = header;
            nextSheet();
        }

        void add(Object... values) throws IOException {
            if (row == MAX_ROWS) {
                nextSheet();
            }
            values(sheet, row++, values);
            if (row % FLUSH_EVERY == 0) {
                sheet.flush();
            }
        }

        void finish() throws IOException {
            sheet.finish();
        }

        private void nextSheet() throws IOException {
            if (sheet != null) {
                sheet.finish();
            }
            sheets++;
            sheet = workbook.newWorksheet(sheets == 1 ? name : name + " " + sheets);
            sheet.freezePane(0, 1);
            header(sheet, 0, header);
            row = 1;
        }
    }

    private static void summary(Worksheet sheet, ReportData data) {
        RunQueries.RunView run = data.run();
        Object[][] facts = {
                {"Run", run.name()}, {"Account", run.accountName()}, {"From", run.periodFrom()}, {"To", run.periodTo()},
                {"Status", run.status()}, {"Rule version", run.ruleVersion()}, {"Started by", data.createdBy()},
                {"Started", run.createdAt()}, {"Completed", run.completedAt()}, {"Matched transactions", run.matched()},
                {"Discrepancies", run.discrepancies()}, {"Open items", run.open()},
                {"Signed by", data.signedOffBy()}, {"Signed", run.signedOffAt()}, {"Note", run.signOffNote()}};
        int row = 0;
        for (Object[] fact : facts) {
            values(sheet, row++, fact);
        }
        row++;
        header(sheet, row++, "File", "Side", "Rows", "Opening balance", "Closing balance");
        for (RunQueries.StatementView file : data.statements()) {
            values(sheet, row++, file.fileName(), file.side() == null ? "both" : file.side().name(), file.totalRecords(),
                    file.openingBalance(), file.closingBalance());
        }
        row++;
        header(sheet, row++, "Rule", "Currency", "Matches", "Transactions", "Accepted difference");
        for (ReportData.RuleLine rule : data.rules()) {
            values(sheet, row++, rule.rule().name(), rule.currency(), rule.groups(), rule.transactions(), rule.difference());
        }
        row++;
        header(sheet, row++, "Open items: side", "Currency", "Age", "Items", "Amount");
        for (ReportData.AgeLine age : data.ages()) {
            values(sheet, row++, age.side().name(), age.currency(), age.age(), age.items(), age.amount());
        }
    }

    private static void header(Worksheet sheet, int row, String... names) {
        for (int i = 0; i < names.length; i++) {
            sheet.value(row, i, names[i]);
            sheet.style(row, i).bold().fillColor("E5E7EB").set();
        }
    }

    private static void values(Worksheet sheet, int row, Object... values) {
        for (int i = 0; i < values.length; i++) {
            switch (values[i]) {
                case null -> { }
                case BigDecimal amount -> {
                    sheet.value(row, i, amount);
                    sheet.style(row, i).format("#,##0.00").set();
                }
                case Integer number -> sheet.value(row, i, number);
                case LocalDate date -> {
                    sheet.value(row, i, date);
                    sheet.style(row, i).format("yyyy-mm-dd").set();
                }
                case Instant time -> {
                    sheet.value(row, i, time.atZone(ZoneOffset.UTC));
                    sheet.style(row, i).format("yyyy-mm-dd hh:mm").set();
                }
                // Inline: value() would keep every text in the memory to write equal ones only once
                default -> sheet.inlineString(row, i, values[i].toString());
            }
        }
    }
}
