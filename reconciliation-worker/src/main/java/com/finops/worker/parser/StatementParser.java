package com.finops.worker.parser;

import java.io.BufferedInputStream;
import java.io.IOException;

/**
 * Reads one file format. A parser only translates; numbering, storing, resuming and the balance
 * check are the same for all formats and happen behind the {@link StatementSink}.
 *
 * <p>Parsers are strict: a line that cannot be read fails the file with a
 * {@link StatementFormatException}. Leaving it out would show up later as a false open item.
 */
public interface StatementParser {

    /** Name of the format, as {@link FormatDetector} returns it. */
    String format();

    void parse(BufferedInputStream input, StatementSink sink) throws IOException;
}
