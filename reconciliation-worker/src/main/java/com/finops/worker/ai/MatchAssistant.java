package com.finops.worker.ai;

import com.finops.worker.matching.Item;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.IntStream;

/**
 * Asks the language model which candidate a bank item belongs to.
 *
 * <p>The same question is asked several times. Models say "95% confident" also when they guess, but
 * a guess comes out differently each time, so only an answer that is repeated counts.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "reconciliation.ai.enabled", havingValue = "true")
public class MatchAssistant {

    static final String NONE = "NONE";
    private static final int MAX_CELL = 140;

    private final ChatModel chat;
    private final JsonMapper json;
    private final String model;
    private final int samples;
    private final String instructions;

    public MatchAssistant(ChatModel chat, JsonMapper json,
                          @Value("${spring.ai.ollama.chat.model}") String model,
                          @Value("${reconciliation.ai.samples}") int samples) {
        this.chat = chat;
        this.json = json;
        this.model = model;
        this.samples = samples;
        try {
            this.instructions = new ClassPathResource("prompts/match-assistant.txt").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * @param question   see {@link #question}
     * @param candidates in the same order as in the question
     * @return empty if the model finds no partner or does not give the same answer again
     * @throws RuntimeException if the model cannot be reached
     */
    public Optional<Suggestion> suggest(String question, List<Item> candidates) {
        List<Answer> answers = new ArrayList<>();
        for (int i = 0; i < samples; i++) {
            Answer answer = ask(question, candidates.size(), i);
            // One doubt is enough. This also makes the common "NONE" cost a single answer
            if (answer.candidate().equals(NONE) || i > 0 && !answer.candidate().equals(answers.getFirst().candidate())) {
                return Optional.empty();
            }
            answers.add(answer);
        }
        return Optional.of(new Suggestion(candidate(answers.getFirst(), candidates), 95, answers.getFirst().analysis()));
    }

    /** The answer of the model; the fields are generated in alphabetical order, so it thinks before it chooses. */
    record Answer(String analysis, String candidate) {
        static final Answer UNUSABLE = new Answer("", NONE);
    }

    Answer ask(String question, int candidates, int sample) {
        var options = OllamaChatOptions.builder()
                .model(model)
                .temperature(sample == 0 ? 0 : 0.7)
                .seed(sample)
                .numPredict(200)
                .disableThinking()
                .outputSchema(schema(candidates))
                .build();
        String text = chat.call(new Prompt(List.of(new SystemMessage(instructions), new UserMessage(question)), options))
                .getResult().getOutput().getText();
        try {
            Answer answer = json.readValue(text, Answer.class);
            return NONE.equals(answer.candidate()) || ids(candidates).contains(answer.candidate()) ? answer : Answer.UNUSABLE;
        } catch (JacksonException | IllegalArgumentException e) {
            log.warn("Unusable answer of {}: {}", model, e.getMessage());
            return Answer.UNUSABLE;
        }
    }

    /** The server enforces the schema, so the model cannot name anything it was not given. */
    private String schema(int candidates) {
        List<String> choices = new ArrayList<>(ids(candidates));
        choices.add(NONE);
        return json.writeValueAsString(Map.of("type", "object",
                "properties", new TreeMap<>(Map.of(
                        "analysis", Map.of("type", "string", "maxLength", 200),
                        "candidate", Map.of("type", "string", "enum", choices))),
                "required", List.of("analysis", "candidate")));
    }

    private static List<String> ids(int candidates) {
        return IntStream.rangeClosed(1, candidates).mapToObj(i -> "C" + i).toList();
    }

    private static Item candidate(Answer answer, List<Item> candidates) {
        return candidates.get(ids(candidates.size()).indexOf(answer.candidate()));
    }

    /** Part of the key of cached answers: other instructions, other answers. */
    public String instructions() {
        return instructions;
    }

    /** The differences are calculated here: language models are bad at arithmetic. */
    public static String question(Item bank, List<Item> candidates, List<PastDecision> past) {
        StringBuilder text = new StringBuilder("Bank item\n| Date | Amount | Name | Reference | Text |\n")
                .append("| %s | %s %s | %s | %s | %s |\n".formatted(bank.date(), amount(bank.amount()), bank.currency(),
                        cell(bank.name()), cell(bank.reference()), cell(bank.description())));
        if (!past.isEmpty()) {
            text.append("\nEarlier decisions for this bank name\n");
            past.forEach(decision -> text.append("- %s: \"%s\", %d times\n".formatted(
                    decision.confirmed() ? "confirmed" : "rejected", cell(decision.ledgerName()), decision.count())));
        }
        text.append("\nCandidates in the ledger\n| Id | Date | Amount | Difference | Name | Reference | Text |\n");
        for (int i = 0; i < candidates.size(); i++) {
            Item item = candidates.get(i);
            text.append("| C%d | %s | %s | %s | %s | %s | %s |\n".formatted(i + 1, item.date(), amount(item.amount()),
                    difference(bank.amount(), item.amount()), cell(item.name()), cell(item.reference()),
                    cell(item.description())));
        }
        return text.toString();
    }

    private static String difference(BigDecimal bank, BigDecimal ledger) {
        BigDecimal difference = bank.abs().subtract(ledger.abs());
        return difference.signum() == 0 ? "0"
                : "%s (%.1f%%)".formatted(amount(difference), 100 * difference.doubleValue() / ledger.abs().doubleValue());
    }

    private static String amount(BigDecimal amount) {
        return amount.stripTrailingZeros().scale() > 2 ? amount.toPlainString() : amount.setScale(2).toPlainString();
    }

    /** The text of a file must not be able to add rows, end the table or fill the whole question. */
    private static String cell(String text) {
        if (text == null || text.isBlank()) {
            return "-";
        }
        String clean = text.replaceAll("[|\\p{Cntrl}\\p{Cf}\\s]+", " ").strip();
        return clean.length() > MAX_CELL ? clean.substring(0, MAX_CELL) + "..." : clean;
    }
}
