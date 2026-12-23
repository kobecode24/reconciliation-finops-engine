package com.finops.worker.parser;

import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * CNAB 240 file in the FEBRABAN layout (Brazil): account statements (segment E) and payment files
 * (segments A and J). 240 characters per line, two implied decimals.
 */
@Component
public class Cnab240Parser implements StatementParser {

    private static final int WIDTH = 240;
    private static final DateTimeFormatter DATE = DateParser.strict("ddMMuuuu");

    @Override
    public String format() {
        return "CNAB";
    }

    @Override
    public void parse(BufferedInputStream input, StatementSink sink) throws IOException {
        var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.ISO_8859_1));
        boolean statement = false;
        int number = 0;
        for (String text; (text = reader.readLine()) != null; ) {
            number++;
            if (text.isBlank()) {
                continue;
            }
            if (text.length() < 14) {
                throw new StatementFormatException(number, "Line is too short for CNAB 240");
            }
            FixedWidthLine line = FixedWidthLine.of(number, text, WIDTH);
            switch (line.at(8)) {
                case '1' -> { // batch header; operation type E is a statement
                    statement = line.at(9) == 'E';
                    if (statement) {
                        sink.opening(signed(line.amount(151, 168, 2), line.at(169)));
                    }
                }
                case '3' -> {
                    switch (line.at(14)) {
                        case 'E' -> sink.row(statementEntry(line));
                        case 'A' -> sink.row(transfer(line));
                        case 'J' -> {
                            if (!"52".equals(line.field(18, 19))) { // J-52 only adds names to J
                                sink.row(slipPayment(line));
                            }
                        }
                        default -> { } // further details
                    }
                }
                case '5' -> {
                    if (statement) {
                        sink.closing(signed(line.amount(60, 77, 2), line.at(78)));
                    }
                }
                default -> { } // file header and trailer
            }
        }
    }

    private static ParsedRow statementEntry(FixedWidthLine line) {
        String history = line.optional(177, 201);
        return new ParsedRow(line.number(), null, line.optional(202, 240),
                signed(line.amount(151, 168, 2), line.at(169)), "BRL", line.date(143, 150, DATE),
                history, history, Map.of("segment", "E", "category", line.field(170, 172)));
    }

    private static ParsedRow transfer(FixedWidthLine line) {
        return new ParsedRow(line.number(), null, line.optional(74, 93),
                line.amount(120, 134, 2).negate(), "BRL", line.date(94, 101, DATE),
                line.optional(44, 73), line.optional(178, 217),
                Map.of("segment", "A", "bank", line.field(21, 23)));
    }

    /** Payment of a boleto. */
    private static ParsedRow slipPayment(FixedWidthLine line) {
        return new ParsedRow(line.number(), null, line.optional(183, 202),
                line.amount(153, 167, 2).negate(), "BRL", line.date(145, 152, DATE),
                line.optional(62, 91), null,
                Map.of("segment", "J", "barcode", line.field(18, 61)));
    }

    private static BigDecimal signed(BigDecimal amount, char debitOrCredit) {
        return debitOrCredit == 'D' ? amount.negate() : amount;
    }
}
