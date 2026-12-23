package com.finops.worker.report;

import com.finops.worker.service.RunQueries;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

/** The complete report with every match and open item, for further work in Excel. */
final class ExcelReport {

    private ExcelReport() {
    }

    static byte[] create(ReportData data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook workbook = new Workbook(out, "FinOps", "1.0")) {
            summary(workbook.newWorksheet("Summary"), data);

            Worksheet open = workbook.newWorksheet("Open items");
            header(open, 0, "Side", "Date", "Age (days)", "Reference", "Counterparty", "Amount", "Currency", "Reason", "Assignee");
            int row = 1;
            for (ReportData.OpenItem item : data.openItems()) {
                values(open, row++, item.side().name(), item.date(), item.ageDays(), item.reference(), item.counterparty(),
                        item.amount(), item.currency(), item.reason().name(), item.assignee());
            }
            finish(open);

            Worksheet matches = workbook.newWorksheet("Matches");
            header(matches, 0, "Match", "Rule", "Side", "Date", "Reference", "Counterparty", "Amount", "Currency", "Difference", "Decided by");
            row = 1;
            for (ReportData.MatchLine line : data.matches()) {
                values(matches, row++, line.groupId().toString(), line.rule().name(), line.side().name(), line.date(),
                        line.reference(), line.counterparty(), line.amount(), line.currency(), line.residual(), line.decidedBy());
            }
            finish(matches);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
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
                default -> sheet.value(row, i, values[i].toString());
            }
        }
    }

    private static void finish(Worksheet sheet) {
        sheet.freezePane(0, 1);
    }
}
