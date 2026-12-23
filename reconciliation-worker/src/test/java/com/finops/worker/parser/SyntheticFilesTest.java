package com.finops.worker.parser;

import com.finops.worker.matching.Item;
import com.finops.worker.matching.MatchResult;
import com.finops.worker.matching.Matcher;
import com.finops.worker.matching.RuleSet;
import com.finops.worker.matching.Side;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Files of the data synthesis service. It knows the business behind them, so the result of the
 * reconciliation can be compared with the truth, for every format.
 */
class SyntheticFilesTest {

    private static final Path SAMPLES = Path.of("src/test/resources/synthetic");
    private static final Map<String, StatementParser> PARSERS = Stream.of(new AbaParser(), new Bai2Parser(),
                    new CamtParser(), new Cfonb120Parser(), new Cnab240Parser(), new CsvParser(new EncodingDetector()),
                    new Mt940Parser(), new NachaParser(), new XlsxParser())
            .collect(Collectors.toMap(StatementParser::format, Function.identity()));

    @ParameterizedTest
    @ValueSource(strings = {"ABA", "BAI2", "CAMT053", "CFONB120", "CNAB", "CSV", "MT940", "NACHA", "XLSX"})
    void resultIsTheTruth(String format) throws IOException {
        JsonNode expected = JsonMapper.shared().readTree(SAMPLES.resolve(format + "/expected.json"));
        List<Item> items = new ArrayList<>();
        try (Stream<Path> files = Files.list(SAMPLES.resolve(format))) {
            for (Path file : files.filter(path -> !path.toString().endsWith(".json")).toList()) {
                boolean bank = file.getFileName().toString().contains("bank");
                items.addAll(read(file, bank ? Side.BANK : Side.ERP, bank ? format : "CSV"));
            }
        }

        MatchResult result = Matcher.match(items, RuleSet.DEFAULT, (from, to, date) -> Optional.empty());

        assertThat(items).allMatch(item -> item.currency().equals(expected.get("currency").asString()));
        assertThat(result.groups().stream().filter(group -> !group.discrepancy())
                .mapToInt(group -> group.bank().size() + group.erp().size()).sum())
                .as("matched").isEqualTo(expected.get("matched").asInt());
        assertThat(result.groups().stream().filter(MatchResult.Group::discrepancy))
                .as("discrepancies").hasSize(expected.get("discrepancies").asInt());
        assertThat(result.open()).as("open").hasSize(expected.get("open").asInt());
    }

    private static List<Item> read(Path file, Side side, String format) throws IOException {
        byte[] content = Files.readAllBytes(file);
        assertThat(FormatDetector.detect(Arrays.copyOf(content, FormatDetector.HEADER_SIZE), "unknown.csv")).isEqualTo(format);
        List<Item> items = new ArrayList<>();
        PARSERS.get(format).parse(new BufferedInputStream(new ByteArrayInputStream(content)), new StatementSink() {
            private BigDecimal expected;

            @Override
            public void opening(BigDecimal balance) {
                expected = balance;
            }

            @Override
            public void row(ParsedRow row) {
                expected = expected == null ? null : expected.add(row.amount());
                items.add(new Item(UUID.randomUUID(), side, row.amount().setScale(4, RoundingMode.HALF_EVEN), row.currency(), row.date(), row.reference(),
                        row.counterparty(), row.description()));
            }

            @Override
            public void closing(BigDecimal balance) {
                assertThat(expected).as("balance of " + file).isEqualByComparingTo(balance);
            }
        });
        return items;
    }
}
