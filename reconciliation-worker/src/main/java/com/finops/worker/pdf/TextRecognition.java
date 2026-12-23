package com.finops.worker.pdf;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Reads the text of a picture with Tesseract. A language model would read it as well, but where it
 * is not sure it writes a plausible number, while Tesseract says how sure it is of every word.
 */
@Component
class TextRecognition {

    private static final int TIMEOUT_SECONDS = 120;

    private final String command;
    private final String languages;

    TextRecognition(@Value("${pdf.tesseract}") String command, @Value("${pdf.languages}") String languages) {
        this.command = command;
        this.languages = languages;
    }

    List<Word> words(BufferedImage page) throws IOException {
        Path directory = Files.createTempDirectory("scan");
        try {
            Path picture = directory.resolve("page.png");
            ImageIO.write(Deskew.straighten(page), "png", picture.toFile());
            // 6: one block of text. The other modes cut a table into columns
            ProcessBuilder tesseract = new ProcessBuilder(command, picture.toString(), directory.resolve("page").toString(),
                    "-l", languages, "--psm", "6", "--dpi", "300", "tsv")
                    .redirectErrorStream(true).redirectOutput(directory.resolve("log").toFile());
            // Its threads wait actively for each other. On a busy machine one thread is many times faster
            tesseract.environment().put("OMP_THREAD_LIMIT", "1");
            Process process = tesseract.start();
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IOException("Tesseract needs more than " + TIMEOUT_SECONDS + " seconds for a page");
            }
            if (process.exitValue() != 0) {
                throw new IOException("Tesseract failed: " + Files.readString(directory.resolve("log")));
            }
            return Files.readAllLines(directory.resolve("page.tsv"), StandardCharsets.UTF_8).stream()
                    .map(line -> line.split("\t", -1))
                    .filter(cells -> cells.length == 12 && cells[0].equals("5") && !cells[11].isBlank())
                    .map(TextRecognition::word).toList();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        } finally {
            try (var files = Files.list(directory)) {
                for (Path file : files.toList()) {
                    Files.delete(file);
                }
            }
            Files.delete(directory);
        }
    }

    /** Columns: level, page, block, paragraph, line, word, left, top, width, height, confidence, text. */
    private static Word word(String[] cells) {
        int left = Integer.parseInt(cells[6]);
        int top = Integer.parseInt(cells[7]);
        return new Word(cells[11], left, left + Integer.parseInt(cells[8]), top, top + Integer.parseInt(cells[9]),
                (int) Double.parseDouble(cells[10]));
    }
}
