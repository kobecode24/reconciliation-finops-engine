package com.finops.worker.pdf;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** Prints random statements the way banks in different countries do, and scans them badly. */
public record SampleStatement(byte[] pdf, BigDecimal opening, BigDecimal closing, List<Row> rows) {

    public record Row(LocalDate date, String text, BigDecimal amount) {
    }

    public enum Layout {
        US("MM/dd/yyyy", '.', ',', "Beginning balance", "Ending balance", "Date", "Description", "Withdrawals", "Deposits", "Balance"),
        UK("dd MMM yyyy", '.', ',', "Balance brought forward", "Balance carried forward", "Date", "Details", "Paid out", "Paid in", "Balance"),
        DE("dd.MM.", ',', '.', "Alter Saldo", "Neuer Saldo", "Datum", "Verwendungszweck", "Betrag"),
        FR("dd/MM/yyyy", ',', ' ', "Ancien solde", "Nouveau solde", "Date", "Libelle", "Debit", "Credit"),
        BR("dd/MM/yyyy", ',', '.', "Saldo anterior", "Saldo final", "Data", "Historico", "Valor", "Saldo");

        final DateTimeFormatter date;
        final DecimalFormat number;
        final String opening;
        final String closing;
        final List<String> columns;

        Layout(String date, char decimal, char group, String opening, String closing, String... columns) {
            this.date = DateTimeFormatter.ofPattern(date, Locale.ENGLISH);
            DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.ENGLISH);
            symbols.setDecimalSeparator(decimal);
            symbols.setGroupingSeparator(group);
            this.number = new DecimalFormat("#,##0.00", symbols);
            this.opening = opening;
            this.closing = closing;
            this.columns = List.of(columns);
        }
    }

    private static final List<String> TEXTS = List.of("Card purchase Riverside Catering 4471", "SEPA Hansen Shipping GmbH",
            "Salary March", "Rent office 12b", "INV-20931 Northwind Traders", "Water works", "Transfer to savings",
            "Metro AG Berlin", "Online shop 88213", "Refund order 5512", "Insurance policy 77-A", "Bank charges");

    public static SampleStatement print(Layout layout, long seed) throws IOException {
        return print(layout, seed, BigDecimal.ZERO);
    }

    /** @param mistake added to the printed closing balance */
    public static SampleStatement print(Layout layout, long seed, BigDecimal mistake) throws IOException {
        Random random = new Random(seed);
        BigDecimal opening = BigDecimal.valueOf(100_000 + random.nextInt(5_000_000), 2);
        BigDecimal balance = opening;
        LocalDate day = LocalDate.of(2026, 3, 1);
        List<Row> rows = new ArrayList<>();
        try (PDDocument document = new PDDocument()) {
            Printer out = new Printer(document, layout);
            out.text(50, "Example Bank", 16);
            out.next(18);
            out.text(50, layout == Layout.DE ? "Kontoauszug vom 31.03.2026" : "Statement of account 7781-2210-04", 10);
            out.next(30);
            out.headings();
            out.next(18);
            out.text(110, layout.opening, 9.5f);
            out.right(layout.columns.size() - 1, layout.number.format(opening));
            out.next(15);
            for (int i = 0; i < 45; i++) {
                day = day.plusDays(random.nextInt(4) == 0 ? 2 : random.nextInt(2));
                if (day.getMonthValue() > 3) {
                    break;
                }
                BigDecimal amount = BigDecimal.valueOf(100 + random.nextInt(random.nextInt(3) == 0 ? 900_000 : 30_000), 2);
                amount = random.nextInt(3) == 0 ? amount : amount.negate();
                balance = balance.add(amount);
                String text = TEXTS.get(random.nextInt(TEXTS.size()));
                out.text(50, layout.date.format(day), 9.5f);
                out.text(110, text, 9.5f);
                out.movement(amount, balance);
                if (random.nextInt(4) == 0) { // the text goes on in the next line
                    String more = "Ref " + (100_000 + random.nextInt(900_000));
                    out.next(11);
                    out.text(110, more, 9.5f);
                    text += " " + more;
                }
                out.next(15);
                rows.add(new Row(day, text, amount));
            }
            out.next(8);
            out.text(110, layout.closing, 9.5f);
            out.right(layout.columns.size() - 1, layout == Layout.DE ? sign(layout, balance.add(mistake)) : signed(layout, balance.add(mistake)));
            out.content.close();
            var bytes = new ByteArrayOutputStream();
            document.save(bytes);
            return new SampleStatement(bytes.toByteArray(), opening, balance, rows);
        }
    }

    private static String signed(Layout layout, BigDecimal amount) {
        return (amount.signum() < 0 ? "-" : "") + layout.number.format(amount.abs());
    }

    private static String sign(Layout layout, BigDecimal amount) {
        return layout.number.format(amount.abs()) + (amount.signum() < 0 ? " S" : " H");
    }

    /** The same pages as pictures: turned a little, blurred, with noise and strong compression. */
    byte[] scan(long seed) throws IOException {
        Random random = new Random(seed);
        try (PDDocument original = Loader.loadPDF(pdf); PDDocument result = new PDDocument()) {
            for (int i = 0; i < original.getNumberOfPages(); i++) {
                BufferedImage page = new PDFRenderer(original).renderImageWithDPI(i, 200, ImageType.GRAY);
                BufferedImage scan = new BufferedImage(page.getWidth(), page.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
                Graphics2D graphics = scan.createGraphics();
                graphics.setColor(Color.WHITE);
                graphics.fillRect(0, 0, page.getWidth(), page.getHeight());
                graphics.rotate(Math.toRadians(random.nextDouble() * 3 - 1.5), page.getWidth() / 2.0, page.getHeight() / 2.0);
                graphics.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                graphics.drawImage(page, 0, 0, null);
                graphics.dispose();
                float[] blur = new float[9];
                Arrays.fill(blur, 1 / 9f);
                scan = new ConvolveOp(new Kernel(3, 3, blur), ConvolveOp.EDGE_NO_OP, null).filter(scan, null);
                for (int y = 0; y < scan.getHeight(); y++) {
                    for (int x = 0; x < scan.getWidth(); x++) {
                        int gray = Math.clamp(scan.getRaster().getSample(x, y, 0) + (int) (random.nextGaussian() * 14), 0, 255);
                        scan.getRaster().setSample(x, y, 0, gray);
                    }
                }
                PDPage paper = new PDPage(PDRectangle.A4);
                result.addPage(paper);
                try (PDPageContentStream content = new PDPageContentStream(result, paper)) {
                    content.drawImage(JPEGFactory.createFromImage(result, scan, 0.5f), 0, 0,
                            PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight());
                }
            }
            var bytes = new ByteArrayOutputStream();
            result.save(bytes);
            return bytes.toByteArray();
        }
    }

    private static final class Printer {
        private final PDDocument document;
        private final Layout layout;
        private final PDFont font = new PDType1Font(FontName.HELVETICA);
        private PDPageContentStream content;
        private float y;

        Printer(PDDocument document, Layout layout) throws IOException {
            this.document = document;
            this.layout = layout;
            newPage();
        }

        private void newPage() throws IOException {
            if (content != null) {
                content.close();
            }
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            content = new PDPageContentStream(document, page);
            y = 780;
        }

        void next(float distance) throws IOException {
            y -= distance;
            if (y < 60) {
                newPage();
                headings();
                y -= 18;
            }
        }

        void headings() throws IOException {
            text(50, layout.columns.get(0), 9.5f);
            text(110, layout.columns.get(1), 9.5f);
            for (int i = 2; i < layout.columns.size(); i++) {
                right(i, layout.columns.get(i));
            }
        }

        void movement(BigDecimal amount, BigDecimal balance) throws IOException {
            String text = layout.number.format(amount.abs());
            switch (layout) {
                case US, UK -> {
                    right(amount.signum() < 0 ? 2 : 3, text);
                    right(4, signed(layout, balance));
                }
                case DE -> right(2, sign(layout, amount));
                case FR -> right(amount.signum() < 0 ? 2 : 3, text);
                case BR -> {
                    right(2, text + (amount.signum() < 0 ? " D" : " C"));
                    right(3, signed(layout, balance));
                }
            }
        }

        /** The columns end at 360, 450 and 540, the last one always at 540. */
        void right(int column, String text) throws IOException {
            float end = 540 - 90 * (layout.columns.size() - 1 - column);
            text(end - font.getStringWidth(text) / 1000 * 9.5f, text, 9.5f);
        }

        void text(float x, String text, float size) throws IOException {
            content.beginText();
            content.setFont(font, size);
            content.newLineAtOffset(x, y);
            content.showText(text);
            content.endText();
        }
    }
}
