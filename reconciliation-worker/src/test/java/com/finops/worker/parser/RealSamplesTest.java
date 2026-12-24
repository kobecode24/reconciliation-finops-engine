package com.finops.worker.parser;

import com.univocity.parsers.csv.CsvParserSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Files of real banks and what has to come out of them, see samples/README.md. */
class RealSamplesTest {

    private static final Path SAMPLES = Path.of("..", "samples");

    /** Finds the bookings of a file without our readers. */
    private static final Pattern MT940 = Pattern.compile("(?m)^:61:");
    private static final Pattern CAMT = Pattern.compile("<(?:\\w+:)?Ntry>");
    private static final Pattern BAI2 = Pattern.compile("(?m)^16,");
    private static final Pattern CFONB = Pattern.compile("(?m)^04");
    private static final Pattern CNAB = Pattern.compile("(?m)^.{13}T.(06|17)");
    private static final Pattern NACHA = Pattern.compile("(?m)^6.{28}(?!0{10})\\d{10}");
    private static final Pattern ABA = Pattern.compile("(?m)^1");
    private static final Pattern CSV = Pattern.compile("\\n(?=.)");

    record Sample(String file, int rows, BigDecimal sum, String opening, String closing, String refusal) {
        @Override
        public String toString() {
            return file;
        }
    }

    static List<Sample> samples() throws IOException {
        var csv = new com.univocity.parsers.csv.CsvParser(new CsvParserSettings());
        return csv.parseAll(Files.newBufferedReader(SAMPLES.resolve("expected.csv"))).stream().skip(1)
                .map(line -> new Sample(line[0], Integer.parseInt(line[2]), new BigDecimal(line[3]), line[4], line[5], line[6]))
                .toList();
    }

    @ParameterizedTest
    @MethodSource("samples")
    void isReadCompletelyOrRefused(Sample sample) throws IOException {
        Path file = SAMPLES.resolve(sample.file());
        assumeTrue(Files.exists(file), "Run samples/download.py for this file");
        byte[] content = Files.readAllBytes(file);

        Import result = new Import();
        String refusal = null;
        String format = FormatDetector.detect(Arrays.copyOf(content, Math.min(content.length, FormatDetector.HEADER_SIZE)),
                file.getFileName().toString());
        try {
            parser(format).parse(new BufferedInputStream(new ByteArrayInputStream(content)), result);
            refusal = result.refusal();
        } catch (StatementFormatException e) {
            refusal = e.getMessage();
        }

        assertThat(result.rows).hasSize(sample.rows());
        assertThat(result.rows.stream().map(ParsedRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(sample.sum());
        assertThat(result.opening).isEqualTo(sample.opening());
        assertThat(result.closing).isEqualTo(sample.closing());
        if (sample.refusal() == null) {
            assertThat(refusal).isNull();
            assertThat(result.rows).allSatisfy(row -> assertThat(row.date()).isNotNull());
            assertThat(result.rows.stream().map(ParsedRow::line).distinct().count()).isEqualTo(bookings(format, content));
        } else {
            assertThat(refusal).contains(sample.refusal());
        }
    }

    @Test
    void everyFileIsListed() throws IOException {
        List<String> listed = samples().stream().map(Sample::file).toList();
        try (Stream<Path> files = Files.walk(SAMPLES)) {
            assertThat(files.filter(Files::isRegularFile).map(file -> SAMPLES.relativize(file).toString())
                    .filter(file -> file.matches("(mt940|camt|bai2|cfonb120|cnab240|nacha|aba|csv)/.*")))
                    .isNotEmpty().allMatch(listed::contains);
        }
    }

    /** Lines of the file that are bookings. A file without line breaks and a workbook cannot be counted this way. */
    private static long bookings(String format, byte[] content) {
        String text = new String(content, StandardCharsets.ISO_8859_1).replace("\r\n", "\n").replace('\r', '\n');
        if (format.equals("NACHA") && !text.strip().contains("\n")) {
            return text.replaceAll("(.{94})", "$1\n").lines().filter(line -> line.startsWith("6")).count();
        }
        if (format.equals("CFONB120") && !text.strip().contains("\n")) {
            return text.replaceAll("(.{120})", "$1\n").lines().filter(line -> line.startsWith("04")).count();
        }
        return switch (format) {
            case "MT940" -> MT940.matcher(text).results().count();
            case "CAMT053" -> CAMT.matcher(text).results().count();
            case "BAI2" -> BAI2.matcher(text).results().count();
            case "CFONB120" -> CFONB.matcher(text).results().count();
            case "CNAB" -> CNAB.matcher(text).results().count();
            case "NACHA" -> NACHA.matcher(text).results().count();
            case "ABA" -> ABA.matcher(text).results().count();
            case "CSV" -> CSV.matcher(text).results().count();
            default -> 2; // both workbooks that can be read have two rows
        };
    }

    private static StatementParser parser(String format) {
        return Stream.of(new Mt940Parser(), new CamtParser(), new Bai2Parser(), new Cfonb120Parser(), new Cnab240Parser(),
                        new NachaParser(), new AbaParser(), new CsvParser(new EncodingDetector()), new XlsxParser())
                .filter(parser -> parser.format().equals(format)).findFirst().orElseThrow();
    }

    /** Checks the balances like the import, but goes on, so that the test can count all rows. */
    private static final class Import implements StatementSink {
        private final List<ParsedRow> rows = new ArrayList<>();
        private String opening;
        private String closing;
        private BigDecimal expected;
        private boolean wrong;

        @Override
        public void opening(BigDecimal balance) {
            opening = opening == null ? balance.toPlainString() : opening;
            expected = balance;
        }

        @Override
        public void row(ParsedRow row) {
            rows.add(row);
            expected = expected == null ? null : expected.add(row.amount());
        }

        @Override
        public void closing(BigDecimal balance) {
            closing = balance.toPlainString();
            wrong |= expected != null && expected.compareTo(balance) != 0;
            expected = null;
        }

        private String refusal() {
            return wrong ? "The balances do not add up"
                    : rows.isEmpty() && opening == null ? "The file contains no transactions" : null;
        }
    }
}
