package com.finops.worker.report;

import com.finops.worker.service.RunQueries;
import org.openpdf.text.Document;
import org.openpdf.text.Element;
import org.openpdf.text.Font;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Phrase;
import org.openpdf.text.Rectangle;
import org.openpdf.text.pdf.BaseFont;
import org.openpdf.text.pdf.ColumnText;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;
import org.openpdf.text.pdf.PdfPageEventHelper;
import org.openpdf.text.pdf.PdfWriter;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** Summary, open items by age and the signature. The single matches are only in the Excel file. */
final class PdfReport {

    /** Longer lists belong into the Excel file. */
    static final int MAX_OPEN_ITEMS = 500;
    private static final Color HEADER = new Color(0x1f, 0x29, 0x37);
    private static final Color LINE = new Color(0xd1, 0xd5, 0xdb);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private final Font title;
    private final Font heading;
    private final Font normal;
    private final Font small;
    private final Font inverse;

    PdfReport() {
        try {
            // Unicode font: names come from all over the world
            BaseFont font = BaseFont.createFont("fonts/DejaVuSans.ttf", BaseFont.IDENTITY_H, BaseFont.EMBEDDED);
            title = new Font(font, 18);
            heading = new Font(font, 12);
            normal = new Font(font, 9);
            small = new Font(font, 7, Font.NORMAL, Color.DARK_GRAY);
            inverse = new Font(font, 7, Font.NORMAL, Color.WHITE);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** @param openItems the first {@link #MAX_OPEN_ITEMS} */
    byte[] create(ReportData data, List<ReportData.OpenItem> openItems) {
        RunQueries.RunView run = data.run();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4, 40, 40, 40, 50);
        PdfWriter writer = PdfWriter.getInstance(document, out);
        writer.setPageEvent(new Footer("Run " + run.id()));
        document.addTitle("Reconciliation report: " + run.name());
        document.open();

        document.add(new Paragraph("Reconciliation report", title));
        document.add(new Paragraph(run.name(), heading));

        PdfPTable facts = table(1.2f, 3f);
        fact(facts, "Account", run.accountName() == null ? "One file with both sides" : run.accountName());
        fact(facts, "Period", run.periodFrom() == null ? "-" : run.periodFrom() + " to " + run.periodTo());
        fact(facts, "Status", run.status());
        fact(facts, "Rules", "Version " + run.ruleVersion());
        fact(facts, "Started", time(run.createdAt()) + " by " + data.createdBy());
        fact(facts, "Completed", time(run.completedAt()));
        fact(facts, "Result", "%d transactions matched, %d discrepancies, %d open items"
                .formatted(run.matched(), run.discrepancies(), run.open()));
        document.add(facts);

        section(document, "Files");
        document.add(rows(new float[]{4, 1, 1, 2, 2}, List.of("File", "Side", "Rows", "Opening balance", "Closing balance"),
                data.statements().stream().map(s -> List.of(s.fileName(), s.side() == null ? "both" : s.side().name(),
                        String.valueOf(s.totalRecords()), money(s.openingBalance()), money(s.closingBalance()))).toList()));

        section(document, "Matches by rule");
        document.add(rows(new float[]{3, 1, 1, 2, 2}, List.of("Rule", "Currency", "Matches", "Transactions", "Accepted difference"),
                data.rules().stream().map(r -> List.of(r.rule().name(), r.currency(), String.valueOf(r.groups()),
                        String.valueOf(r.transactions()), money(r.difference()))).toList()));

        section(document, "Open items by age");
        document.add(rows(new float[]{1, 1, 2, 1, 2}, List.of("Side", "Currency", "Age", "Items", "Amount"),
                data.ages().stream().map(a -> List.of(a.side().name(), a.currency(), a.age(),
                        String.valueOf(a.items()), money(a.amount()))).toList()));

        section(document, "Open items");
        document.add(rows(new float[]{1, 1.6f, 1, 2.4f, 3, 2, 1, 3.4f},
                List.of("Side", "Date", "Days", "Reference", "Counterparty", "Amount", "Curr.", "Reason"),
                openItems.stream().map(i -> List.of(i.side().name(), i.date().toString(),
                        String.valueOf(i.ageDays()), text(i.reference()), text(i.counterparty()), money(i.amount()),
                        i.currency(), i.reason().name().toLowerCase(Locale.ROOT).replace('_', ' '))).toList()));
        int more = data.ages().stream().mapToInt(ReportData.AgeLine::items).sum() - openItems.size();
        if (more > 0) {
            document.add(new Paragraph("%d more open items are in the Excel report.".formatted(more), small));
        }

        section(document, "Sign-off");
        if (run.signedOffAt() == null) {
            document.add(new Paragraph("Draft. This run is not signed off.", normal));
        } else {
            PdfPTable signature = table(1.2f, 3f);
            fact(signature, "Signed by", data.signedOffBy());
            fact(signature, "Time", time(run.signedOffAt()));
            fact(signature, "Note", text(run.signOffNote()));
            document.add(signature);
        }
        document.close();
        return out.toByteArray();
    }

    private void section(Document document, String text) {
        Paragraph paragraph = new Paragraph(text, heading);
        paragraph.setSpacingBefore(16);
        paragraph.setSpacingAfter(6);
        document.add(paragraph);
    }

    private static PdfPTable table(float... widths) {
        PdfPTable table = new PdfPTable(widths);
        table.setWidthPercentage(100);
        table.setSpacingBefore(8);
        return table;
    }

    private void fact(PdfPTable table, String name, String value) {
        for (Phrase phrase : List.of(new Phrase(name, small), new Phrase(value, normal))) {
            PdfPCell cell = new PdfPCell(phrase);
            cell.setBorder(Rectangle.NO_BORDER);
            cell.setPadding(3);
            table.addCell(cell);
        }
    }

    /** Columns that hold only numbers are aligned to the right. */
    private Element rows(float[] widths, List<String> header, List<List<String>> rows) {
        if (rows.isEmpty()) {
            return new Paragraph("None", normal);
        }
        PdfPTable table = table(widths);
        table.setHeaderRows(1);
        for (int i = 0; i < header.size(); i++) {
            table.addCell(cell(new Phrase(header.get(i), inverse), HEADER, isNumber(rows, i)));
        }
        for (List<String> row : rows) {
            for (int i = 0; i < row.size(); i++) {
                table.addCell(cell(new Phrase(row.get(i), small), null, isNumber(rows, i)));
            }
        }
        return table;
    }

    private static boolean isNumber(List<List<String>> rows, int column) {
        return rows.stream().allMatch(row -> row.get(column).matches("-|-?[\\d,]+(\\.\\d+)?"));
    }

    private static PdfPCell cell(Phrase phrase, Color background, boolean right) {
        PdfPCell cell = new PdfPCell(phrase);
        cell.setPadding(4);
        cell.setBorder(Rectangle.BOTTOM);
        cell.setBorderColor(LINE);
        cell.setBackgroundColor(background);
        cell.setHorizontalAlignment(right ? Element.ALIGN_RIGHT : Element.ALIGN_LEFT);
        return cell;
    }

    private static String money(BigDecimal amount) {
        return amount == null ? "-" : String.format(Locale.ROOT, "%,.2f", amount.setScale(2, RoundingMode.HALF_EVEN));
    }

    private static String time(Instant time) {
        return time == null ? "-" : TIME.format(time);
    }

    private static String text(String text) {
        return text == null || text.isBlank() ? "-" : text;
    }

    private final class Footer extends PdfPageEventHelper {
        private final String text;

        private Footer(String text) {
            this.text = text;
        }

        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            ColumnText.showTextAligned(writer.getDirectContent(), Element.ALIGN_LEFT,
                    new Phrase(text, small), document.left(), 30, 0);
            ColumnText.showTextAligned(writer.getDirectContent(), Element.ALIGN_RIGHT,
                    new Phrase("Page " + writer.getPageNumber(), small), document.right(), 30, 0);
        }
    }
}
