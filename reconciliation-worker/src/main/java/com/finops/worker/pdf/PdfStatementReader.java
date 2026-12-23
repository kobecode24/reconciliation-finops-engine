package com.finops.worker.pdf;

import com.finops.worker.parser.StatementFormatException;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.StreamSupport;

/** Reads bank statements in PDF files, printed by the bank or scanned. */
@Component
@RequiredArgsConstructor
public class PdfStatementReader {

    private static final int MAX_PAGES = 100;
    /** Resolution that Tesseract recommends. */
    private static final int SCAN_DPI = 300;
    /** Larger pages, for example a poster, would need gigabytes at this resolution. */
    private static final float MAX_PAGE_POINTS = 1700;
    /** A scan can carry a few words of text, such as a page number or a watermark. */
    private static final int MIN_WORDS = 15;

    private final TextRecognition recognition;

    public StatementDraft read(byte[] pdf) throws IOException {
        try (PDDocument document = open(pdf)) {
            List<List<Word>> pages = new ArrayList<>();
            boolean scanned = false;
            for (int page = 0; page < document.getNumberOfPages(); page++) {
                List<Word> words = words(document, page);
                if (words.size() < MIN_WORDS && hasPicture(document.getPage(page))) {
                    List<Word> recognized = recognition.words(render(document, page, SCAN_DPI));
                    if (recognized.size() > words.size()) {
                        words = recognized;
                        scanned = true;
                    }
                }
                pages.add(words);
            }
            return new StatementLayout(pages, scanned).read();
        }
    }

    /** @param page from 1 */
    public byte[] picture(byte[] pdf, int page) throws IOException {
        try (PDDocument document = open(pdf)) {
            if (page < 1 || page > document.getNumberOfPages()) {
                throw new IllegalArgumentException("The file has no page " + page);
            }
            var png = new ByteArrayOutputStream();
            ImageIO.write(render(document, page - 1, 110), "png", png);
            return png.toByteArray();
        }
    }

    private static PDDocument open(byte[] pdf) throws IOException {
        PDDocument document;
        try {
            document = Loader.loadPDF(pdf);
        } catch (InvalidPasswordException e) {
            throw new StatementFormatException("The PDF is protected with a password");
        } catch (IOException e) {
            throw new StatementFormatException("The PDF is damaged");
        }
        if (document.getNumberOfPages() > MAX_PAGES) {
            document.close();
            throw new StatementFormatException("The PDF has more than " + MAX_PAGES + " pages");
        }
        return document;
    }

    private static boolean hasPicture(PDPage page) {
        PDResources resources = page.getResources();
        return resources != null && StreamSupport.stream(resources.getXObjectNames().spliterator(), false)
                .anyMatch(resources::isImageXObject);
    }

    private static BufferedImage render(PDDocument document, int page, float dpi) throws IOException {
        var box = document.getPage(page).getCropBox();
        if (Math.max(box.getWidth(), box.getHeight()) > MAX_PAGE_POINTS) {
            throw new StatementFormatException("Page %d is larger than A3".formatted(page + 1));
        }
        return new PDFRenderer(document).renderImageWithDPI(page, dpi, ImageType.GRAY);
    }

    private static List<Word> words(PDDocument document, int page) throws IOException {
        List<Word> words = new ArrayList<>();
        PDFTextStripper stripper = new PDFTextStripper() {
            @Override
            protected void writeString(String text, List<TextPosition> letters) {
                Word word = null;
                for (TextPosition letter : letters) {
                    if (letter.getUnicode().isBlank()) {
                        word = finish(word);
                        continue;
                    }
                    float bottom = letter.getYDirAdj();
                    Word next = new Word(letter.getUnicode(), letter.getXDirAdj(),
                            letter.getXDirAdj() + letter.getWidthDirAdj(), bottom - letter.getHeightDir(), bottom, 100);
                    word = word == null ? next : word.join(next, "");
                }
                finish(word);
            }

            private Word finish(Word word) {
                if (word != null) {
                    words.add(word);
                }
                return null;
            }
        };
        stripper.setSortByPosition(true);
        stripper.setStartPage(page + 1);
        stripper.setEndPage(page + 1);
        stripper.writeText(document, Writer.nullWriter());
        return words;
    }
}
