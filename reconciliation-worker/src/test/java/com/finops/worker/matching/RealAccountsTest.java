package com.finops.worker.matching;

import com.finops.worker.matching.Side;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real accounts, see samples/README.md. Another folder: -Daccounts=../samples/real-volume/tse/out/2022
 */
class RealAccountsTest {

    private static final Path FOLDER = Path.of(System.getProperty("accounts", "../samples/real-pairs/tse"));

    @Test
    @DisplayName("the same files give the same result, whatever ids their rows get")
    void idsDoNotMatter() throws IOException {
        try (Stream<Path> folders = Files.list(FOLDER)) {
            List<Path> accounts = folders.filter(folder -> Files.exists(folder.resolve("ledger.csv"))).sorted().toList();
            assertThat(accounts).isNotEmpty();
            List<String> different = accounts.parallelStream().filter(account -> {
                List<Item> items = read(account);
                return !result(items).equals(result(withOtherIds(items)));
            }).map(account -> account.getFileName().toString()).toList();
            assertThat(different).as("of %s accounts", accounts.size()).isEmpty();
        }
    }

    private static List<List<String>> result(List<Item> items) {
        return Matcher.match(items, RuleSet.DEFAULT, (from, to, date) -> Optional.empty()).groups().stream()
                .map(group -> Stream.of(group.bank(), group.erp()).flatMap(Collection::stream).map(RealAccountsTest::content).sorted().toList())
                .sorted((a, b) -> a.toString().compareTo(b.toString())).toList();
    }

    private static String content(Item item) {
        return String.join("|", item.side().name(), item.date().toString(), item.amount().toString(), item.name(), item.reference());
    }

    private static List<Item> withOtherIds(List<Item> items) {
        Random random = new Random(7);
        return items.stream().map(item -> new Item(new UUID(random.nextLong(), random.nextLong()), item.side(), item.amount(),
                item.currency(), item.date(), item.reference(), item.name(), item.description())).toList();
    }

    private static List<Item> read(Path account) {
        List<Item> items = new ArrayList<>();
        for (Side side : Side.values()) {
            try (Stream<String> lines = Files.lines(account.resolve(side == Side.BANK ? "bank.csv" : "ledger.csv"))) {
                lines.skip(1).map(line -> line.split(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)", -1)).forEach(cell -> items.add(new Item(
                        new UUID(0, items.size()), side, new BigDecimal(cell[2]), "BRL", LocalDate.parse(cell[1]), blankToNull(cell[4]),
                        cell[3].replaceAll("^\"|\"$", ""), null)));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return items;
    }

    private static String blankToNull(String text) {
        return text.isBlank() ? null : text;
    }
}
