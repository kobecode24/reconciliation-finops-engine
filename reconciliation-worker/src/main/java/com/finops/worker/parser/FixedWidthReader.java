package com.finops.worker.parser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;

/**
 * The records of a fixed-width file. Some banks send them without line breaks, as one long line;
 * the records are then cut by their width.
 */
final class FixedWidthReader {

    /** Ctrl-Z, with which old systems end a file. */
    private static final String END_OF_FILE = "\u001A";

    private final BufferedReader reader;
    private final int width;
    private String text = "";
    private int position;
    private int number;

    FixedWidthReader(InputStream input, int width) {
        this.reader = TextReader.open(input);
        this.width = width;
    }

    /** @return the next record that is not blank, or null at the end */
    FixedWidthLine next() throws IOException {
        while (true) {
            if (position >= text.length()) {
                text = reader.readLine();
                position = 0;
                if (text == null) {
                    text = "";
                    return null;
                }
                if (text.length() > width && text.length() % width != 0) {
                    String rest = text.substring(width);
                    if (!rest.isBlank()) {
                        throw new StatementFormatException(number + 1, "The line has %d characters instead of %d"
                                .formatted(text.length(), width));
                    }
                    text = text.substring(0, width);
                }
            }
            number++;
            String record = text.substring(position, Math.min(position + width, text.length()));
            position += width;
            if (!record.isBlank() && !record.strip().equals(END_OF_FILE)) {
                return FixedWidthLine.of(number, record, width);
            }
        }
    }
}
