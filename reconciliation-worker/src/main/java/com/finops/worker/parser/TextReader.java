package com.finops.worker.parser;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Text of a bank file. The formats do not say which encoding they use, and banks send both UTF-8
 * and Windows-1252. A line with an umlaut in Windows-1252 is practically never valid UTF-8, so
 * every line tells by itself. This also finds the first umlaut after megabytes of plain ASCII.
 */
final class TextReader extends Reader {

    private static final Charset WINDOWS = Charset.forName("windows-1252");
    private static final char BYTE_ORDER_MARK = '\uFEFF';

    private final InputStream input;
    private String line = "";
    private int position;
    private boolean first = true;

    private TextReader(InputStream input) {
        this.input = input;
    }

    static BufferedReader open(InputStream input) {
        return new BufferedReader(new TextReader(input));
    }

    @Override
    public int read(char[] buffer, int offset, int length) throws IOException {
        while (position == line.length()) {
            line = nextLine();
            position = 0;
            if (line == null) {
                line = "";
                return -1;
            }
        }
        int count = Math.min(length, line.length() - position);
        line.getChars(position, position + count, buffer, offset);
        position += count;
        return count;
    }

    /** @return the line with its line break, or null at the end */
    private String nextLine() throws IOException {
        var bytes = new ByteArrayOutputStream(256);
        for (int next; (next = input.read()) >= 0; ) {
            bytes.write(next);
            if (next == '\n') {
                break;
            }
        }
        if (bytes.size() == 0) {
            return null;
        }
        String text = decode(bytes.toByteArray());
        boolean marked = first && text.charAt(0) == BYTE_ORDER_MARK;
        first = false;
        return marked ? text.substring(1) : text;
    }

    private static String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, WINDOWS);
        }
    }

    @Override
    public void close() throws IOException {
        input.close();
    }
}
