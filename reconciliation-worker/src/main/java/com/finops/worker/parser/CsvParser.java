package com.finops.worker.parser;

import com.univocity.parsers.common.TextParsingException;
import com.univocity.parsers.csv.CsvParserSettings;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.InputStreamReader;

/** CSV with a header line, separated by comma, semicolon or tab. See {@link TableReader}. */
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

        var csv = new com.univocity.parsers.csv.CsvParser(settings);
        try {
            csv.beginParsing(new InputStreamReader(input, encodingDetector.detect(input)));
            String[] header = csv.parseNext();
            if (header == null) {
                throw new StatementFormatException("The file is empty");
            }
            TableReader table = new TableReader(header);
            for (String[] values; (values = csv.parseNext()) != null; ) {
                sink.row(table.read((int) csv.getContext().currentLine(), values));
            }
        } catch (TextParsingException e) {
            throw new StatementFormatException((int) e.getLineIndex() + 1, "Not valid CSV");
        } finally {
            csv.stopParsing();
        }
    }
}
