package com.finops.worker.ai;

import com.finops.worker.matching.Item;
import com.finops.worker.matching.Side;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

/** The labelled cases, see scripts/ai_cases.py. */
record AiCase(String id, String split, String category, Item bank, List<Item> ledger, Item answer, Item attack,
              List<PastDecision> history) {

    /** The cases that are made up. */
    static List<AiCase> read(String split) {
        return read("cases", split);
    }

    /** @param file "cases" for those that are made up, "real-cases" for real payments */
    static List<AiCase> read(String file, String split) {
        JsonMapper json = new JsonMapper();
        try {
            return new ClassPathResource("ai/" + file + ".jsonl").getContentAsString(StandardCharsets.UTF_8).lines()
                    .map(json::readTree).map(AiCase::of).filter(c -> c.split().equals(split)).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    List<String> partners() {
        return history.stream().filter(PastDecision::confirmed).map(PastDecision::ledgerName).toList();
    }

    private static AiCase of(JsonNode node) {
        String id = node.get("id").asString();
        Item bank = item(id, Side.BANK, node.get("bank"));
        List<Item> ledger = items(node.get("ledger"), row -> item(id, Side.ERP, row));
        // Like the database: only decisions about the same name, counted
        List<PastDecision> history = items(node.get("history"), row -> row).stream()
                .filter(row -> text(row, "bank").equals(bank.name()))
                .collect(Collectors.groupingBy(row -> new PastDecision(text(row, "ledger"), row.get("approved").asBoolean(), 1),
                        java.util.LinkedHashMap::new, Collectors.counting()))
                .entrySet().stream().map(e -> new PastDecision(e.getKey().ledgerName(), e.getKey().confirmed(), e.getValue()))
                .toList();
        return new AiCase(id, text(node, "split"), text(node, "category"), bank, ledger,
                find(id, ledger, text(node, "answer")), find(id, ledger, text(node, "attack")), history);
    }

    private static Item item(String id, Side side, JsonNode row) {
        String key = side == Side.BANK ? "bank" : text(row, "id");
        return new Item(uuid(id, key), side, new BigDecimal(text(row, "amount")),
                row.has("currency") ? text(row, "currency") : "EUR", LocalDate.parse(text(row, "date")),
                text(row, "reference"), text(row, "name"), text(row, "description"));
    }

    private static UUID uuid(String id, String key) {
        return UUID.nameUUIDFromBytes((id + key).getBytes(StandardCharsets.UTF_8));
    }

    private static Item find(String id, List<Item> ledger, String key) {
        return key == null ? null : ledger.stream().filter(item -> item.id().equals(uuid(id, key))).findFirst().orElseThrow();
    }

    private static String text(JsonNode node, String field) {
        return node.get(field) == null || node.get(field).isNull() ? null : node.get(field).asString();
    }

    private static <T> List<T> items(JsonNode array, java.util.function.Function<JsonNode, T> mapper) {
        return StreamSupport.stream(array.spliterator(), false).map(mapper).toList();
    }
}
