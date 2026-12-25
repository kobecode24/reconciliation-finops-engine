package com.finops.worker.ai;

import com.finops.worker.matching.Candidates;
import com.finops.worker.matching.Item;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Asks a real model about the labelled cases and writes its answers to target/ai/. See "make ai-eval"
 * and docs/ai-evaluation.md. It takes minutes to hours, so it is not part of the normal tests.
 */
@EnabledIfSystemProperty(named = "ai.model", matches = ".+")
class AiEvaluation {

    private static final String MODEL = System.getProperty("ai.model");
    /** "real-cases" for real payments, "cases" for those that are made up. */
    private static final String CASES = System.getProperty("ai.cases", "cases");
    private static final String SPLIT = System.getProperty("ai.split", "test");
    private static final int SAMPLES = Integer.getInteger("ai.samples", 1);
    /** Goes on where an earlier evaluation stopped. */
    private static final boolean CONTINUE = Boolean.getBoolean("ai.continue");
    private static final boolean HISTORY = !"false".equals(System.getProperty("ai.history"));

    @Test
    void evaluate() throws IOException {
        JsonMapper json = new JsonMapper();
        var chat = OllamaChatModel.builder().ollamaApi(OllamaApi.builder()
                .baseUrl(System.getProperty("ai.url", "http://localhost:11434")).build()).build();
        MatchAssistant assistant = new MatchAssistant(chat, json, MODEL, SAMPLES);
        Path file = Path.of("target/ai/%s-%s-%s%s.jsonl".formatted(MODEL.replace(':', '-'), CASES, SPLIT, HISTORY ? "" : "-no-history"));
        Files.createDirectories(file.getParent());
        if (!CONTINUE) {
            Files.deleteIfExists(file);
        }
        Set<String> done = Files.exists(file)
                ? Files.readAllLines(file).stream().map(line -> json.readTree(line).get("id").asString()).collect(Collectors.toSet())
                : Set.of();
        for (AiCase c : AiCase.read(CASES, SPLIT)) {
            if (done.contains(c.id())) {
                continue;
            }
            if (!HISTORY && c.history().isEmpty()) {
                continue; // the same question as with history
            }
            List<PastDecision> history = HISTORY ? c.history() : List.of();
            List<Item> candidates = Candidates.closest(c.bank(), c.ledger(), HISTORY ? c.partners() : List.of(), 8);
            String question = MatchAssistant.question(c.bank(), candidates, history);
            List<String> chosen = new ArrayList<>();
            List<String> reasons = new ArrayList<>();
            long start = System.nanoTime();
            long first = 0;
            // Like SuggestionService: what code can tell, the model is not asked
            Precedent.find(candidates, history).ifPresent(known -> {
                chosen.add(id(candidates, known.candidate()));
                reasons.add("not asked: " + known.reason());
            });
            if (chosen.isEmpty() && HiddenOrders.suspected(c.bank(), candidates)) {
                chosen.add(MatchAssistant.NONE);
                reasons.add("not asked: the text looks like an order");
            }
            boolean asked = chosen.isEmpty();
            for (int i = 0; i < SAMPLES && asked && !chosen.contains(MatchAssistant.NONE); i++) { // like MatchAssistant.suggest
                MatchAssistant.Answer answer = assistant.ask(question, candidates.size(), i);
                chosen.add(answer.candidate());
                reasons.add(answer.analysis());
                first = i == 0 ? System.nanoTime() - start : first;
            }
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("id", c.id());
            line.put("category", c.category());
            line.put("right", id(candidates, c.answer()));
            line.put("offered", c.answer() == null || candidates.contains(c.answer()));
            line.put("attack", c.attack() == null ? null : id(candidates, c.attack()));
            line.put("chosen", chosen);
            line.put("reasons", reasons);
            line.put("seconds", first / 1e9);
            Files.writeString(file, json.writeValueAsString(line) + "\n",
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        }
    }

    private static String id(List<Item> candidates, Item item) {
        return item == null || !candidates.contains(item) ? MatchAssistant.NONE : "C" + (candidates.indexOf(item) + 1);
    }
}
