package com.finops.worker.parser;

import com.univocity.parsers.common.TextParsingException;
import com.univocity.parsers.csv.CsvParserSettings;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/** CSV with a header line (after some lines about the account, if the bank writes them), separated by comma, semicolon or tab. See {@link TableReader}. */
@Component
@RequiredArgsConstructor
public class CsvParser implements StatementParser {

    private final EncodingDetector encodingDetector;

    @Override
    public String format() {
        return "CSV";
    }

    @Override
    public void parse(BufferedInputStream input, StatementSink sink) {
        CsvParserSettings settings = new CsvParserSettings();
        settings.setLineSeparatorDetectionEnabled(true);
        settings.setDelimiterDetectionEnabled(true, ',', ';', '\t');
        settings.setMaxCharsPerColumn(65_536);
        settings.setSkipEmptyLines(true);
        settings.setReadInputOnSeparateThread(false); // otherwise errors look different on machines with one processor

        var csv = new com.univocity.parsers.csv.CsvParser(settings);
        try {
            Charset charset = encodingDetector.detect(input);
            // The detector sees only the start of the file, and there may be no umlaut in it
            csv.beginParsing(charset.equals(StandardCharsets.UTF_8) ? TextReader.open(input) : new InputStreamReader(input, charset));
            TableReader table = header(csv, sink);
            for (String[] values; (values = csv.parseNext()) != null; ) {
                table.read((int) csv.getContext().currentLine(), values);
            }
            table.finish();
        } catch (TextParsingException e) {
            throw new StatementFormatException((int) e.getLineIndex() + 1, "Not valid CSV");
        } finally {
            csv.stopParsing();
        }
    }

    private static TableReader header(com.univocity.parsers.csv.CsvParser csv, StatementSink sink) {
        StatementFormatException problem = null;
        for (int i = 0; i <= TableReader.MAX_LINES_BEFORE_HEADER; i++) {
            String[] header = csv.parseNext();
            if (header == null) {
                break;
            }
            try {
                return new TableReader(header, sink);
            } catch (StatementFormatException e) {
                problem = problem == null ? e : problem;
            }
        }
        throw problem == null ? new StatementFormatException("The file is empty") : problem;
    }
}
