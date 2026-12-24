package com.finops.worker.parser;

import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Set;

/**
 * CNAB 240 file in the FEBRABAN layout (Brazil): account statements (segment E), payment files
 * (segments A and J) and boletos that customers paid (segments T and U). 240 characters per line, two implied decimals.
 */
@Component
public class Cnab240Parser implements StatementParser {

    private static final int WIDTH = 240;
    private static final DateTimeFormatter DATE = DateParser.strict("ddMMuuuu");
    private static final String SANTANDER = "033";
    /** Paid, also after it was written off. The other movements of a boleto carry no money. */
    private static final Set<String> PAID = Set.of("06", "17");

    @Override
    public String format() {
        return "CNAB";
    }

    @Override
    public void parse(BufferedInputStream input, StatementSink sink) throws IOException {
        var reader = new FixedWidthReader(input, WIDTH);
        boolean statement = false;
        FixedWidthLine title = null; // segment T, the money is in the U behind it
        int count = 0;
        boolean complete = false;
        for (FixedWidthLine line; (line = reader.next()) != null; ) {
            count++;
            if (statement && line.at(8) != '3' && line.at(8) != '5') {
                throw new StatementFormatException(line.number(), "The statement before has no closing balance");
            }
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
                        case 'T' -> title = line;
                        case 'U' -> {
                            if (title == null) {
                                throw new StatementFormatException(line.number(), "Segment U without the segment T before");
                            }
                            if (PAID.contains(title.field(16, 17))) {
                                sink.row(slipReceipt(title, line));
                            }
                            title = null;
                        }
                        default -> { } // further details
                    }
                }
                case '5' -> {
                    if (statement) {
                        sink.closing(signed(line.amount(60, 77, 2), line.at(78)));
                        statement = false;
                    }
                }
                case '9' -> {
                    String expected = line.field(24, 29);
                    if (!expected.isEmpty() && (!expected.matches("\\d+") || Integer.parseInt(expected) != count)) {
                        throw new StatementFormatException(line.number(),
                                "The file should have %s lines, but has %d. Lines may be missing".formatted(expected, count));
                    }
                    complete = true;
                }
                default -> { } // file header
            }
        }
        if (!complete) {
            throw new StatementFormatException("The file has no trailer (record 9) at the end. It may be incomplete");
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

    /**
     * A customer paid a boleto. The bank credits what is left after its fees, which is the net
     * amount. Santander has its own positions in segment T.
     */
    private static ParsedRow slipReceipt(FixedWidthLine title, FixedWidthLine money) {
        boolean santander = SANTANDER.equals(title.field(1, 3));
        String document = zeroToNull(santander ? title.field(55, 69) : title.field(59, 73));
        String bankNumber = santander ? title.field(41, 53) : title.field(38, 57);
        String name = zeroToNull(santander ? title.field(144, 183) : title.field(149, 188));
        BigDecimal paid = money.amount(78, 92, 2);
        BigDecimal net = money.amount(93, 107, 2);
        boolean credited = !money.field(146, 153).matches("0*");
        return new ParsedRow(title.number(), null, document != null ? document : zeroToNull(bankNumber),
                net.signum() > 0 ? net : paid, "BRL",
                credited ? money.date(146, 153, DATE) : money.date(138, 145, DATE),
                name, null, Map.of("segment", "T", "movement", title.field(16, 17), "bankNumber", bankNumber,
                "paid", paid.toPlainString(), "net", net.toPlainString()));
    }

    private static String zeroToNull(String value) {
        return value.matches("0*") ? null : value;
    }

    private static BigDecimal signed(BigDecimal amount, char debitOrCredit) {
        return debitOrCredit == 'D' ? amount.negate() : amount;
    }
}
