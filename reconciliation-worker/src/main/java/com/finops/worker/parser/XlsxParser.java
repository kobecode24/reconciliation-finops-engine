package com.finops.worker.parser;

import org.dhatim.fastexcel.reader.Cell;
import org.dhatim.fastexcel.reader.CellType;
import org.dhatim.fastexcel.reader.ExcelReaderException;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Row;
import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Iterator;
import java.util.stream.Stream;

/** First sheet of an Excel workbook, with a header row. See {@link TableReader}. */
@Component
public class XlsxParser implements StatementParser {

    @Override
    public String format() {
        return "XLSX";
    }

    @Override
    public void parse(BufferedInputStream input, StatementSink sink) throws IOException {
        // Once the file is in memory, every further I/O error means that the file is damaged
        InputStream content = new ByteArrayInputStream(input.readAllBytes());
        try (ReadableWorkbook workbook = new ReadableWorkbook(content);
             Stream<Row> stream = workbook.getFirstSheet().openStream()) {
            Iterator<Row> rows = stream.iterator();
            if (!rows.hasNext()) {
                throw new StatementFormatException("The file is empty");
            }
            TableReader table = null;
            StatementFormatException problem = null;
            String[] header = {};
            for (int i = 0; table == null && i <= TableReader.MAX_LINES_BEFORE_HEADER && rows.hasNext(); i++) {
                Row row = rows.next();
                header = new String[row.getCellCount()];
                for (int column = 0; column < header.length; column++) {
                    header[column] = text(row, column);
                }
                try {
                    table = new TableReader(header, sink);
                } catch (StatementFormatException e) {
                    problem = problem == null ? e : problem;
                }
            }
            if (table == null) {
                throw problem;
            }
            while (rows.hasNext()) {
                Row row = rows.next();
                String[] values = new String[header.length];
                boolean[] numbers = new boolean[header.length];
                for (int i = 0; i < header.length; i++) {
                    values[i] = i == table.dateColumn() ? date(row, i) : text(row, i);
                    numbers[i] = row.getOptionalCell(i).map(cell -> cell.getType() == CellType.NUMBER).orElse(false);
                }
                table.read(row.getRowNum(), values, numbers);
            }
            table.finish();
        } catch (ExcelReaderException | IOException | UncheckedIOException e) {
            throw new StatementFormatException("Not a valid Excel file. It may be incomplete");
        }
    }

    private static String text(Row row, int index) {
        return row.getOptionalCell(index).map(Cell::getRawValue).orElse(null);
    }

    /** Excel stores dates as numbers of days. */
    private static String date(Row row, int index) {
        return row.getOptionalCell(index)
                .map(cell -> cell.getType() == CellType.NUMBER && !cell.getRawValue().matches("\\d{8}")
                        ? cell.asDate().toLocalDate().toString()
                        : cell.getRawValue())
                .orElse(null);
    }
}
