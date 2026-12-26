package com.finops.worker.ai;

import com.finops.worker.matching.Candidates;
import com.finops.worker.matching.Item;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.Generation;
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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Asks the language model which candidate a bank item belongs to. It only has to recognize the
 * company; everything that can be calculated is checked before.
 *
 * <p>Its choice is checked: if the names alone do not say it, a second question shows the model only the two names. Among
 * several candidates it tends to take one even if none is right.
 *
 * <p>With {@code reconciliation.ai.samples} above 1, only an answer that is repeated counts. Models say "95%
 * confident" also when they guess, but a guess comes out differently each time.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "reconciliation.ai.enabled", havingValue = "true")
public class MatchAssistant {

    static final String NONE = "NONE";
    /**
     * Not what the model says about itself, but what was measured with real names: 185 of 195 suggestions were right, so
     * with 95% certainty at least 90 of 100 are. See docs/ai-evaluation.md; measure again for another model.
     */
    static final int CONFIDENCE = 90;
    private static final int MAX_CELL = 140;
    /** Stands in the place of the model, because it was not asked. */
    private static final String SHORT_FORM = "short form of the name";
    /** "INV-1001", "RE 2026/17" without the "RE", "80273" */
    private static final Pattern NUMBER = Pattern.compile("(?:[A-Za-z]{1,5}-?)?\\d[\\d/-]{2,20}");
    /** The name of the payment in {@link #question}. No text of a file can add such a line, see {@link #cell}. "-" is no name. */
    private static final Pattern NAME = Pattern.compile("^Payment\nName: (?!-\n)(.+)\n");
    /** "candidate C1, ", "(C1)", but not the C1 in "INV-C1" */
    private static final Pattern LABEL = Pattern.compile(
            "(?<open> ?\\()?(?:candidate )?(?<![\\w-])C(?<number>\\d)\\b(?<close>\\))?(?<after>[,:]? )?");

    private final ChatModel chat;
    private final JsonMapper json;
    private final String model;
    private final int samples;
    private final String instructions;
    private final String checkInstructions;

    public MatchAssistant(ChatModel chat, JsonMapper json,
                          @Value("${spring.ai.ollama.chat.model}") String model,
                          @Value("${reconciliation.ai.samples}") int samples) {
        this.chat = chat;
        this.json = json;
        this.model = model;
        this.samples = samples;
        this.instructions = read("prompts/match-assistant.txt");
        this.checkInstructions = read("prompts/same-company.txt");
    }

    private static String read(String file) {
        try {
            return new ClassPathResource(file).getContentAsString(StandardCharsets.UTF_8);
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
        Optional<Suggestion> shortForm = shortForm(question, candidates);
        if (shortForm.isPresent()) {
            return shortForm;
        }
        List<Answer> answers = new ArrayList<>();
        for (int i = 0; i < samples; i++) {
            Answer answer = choose(question, candidates, i);
            // One doubt is enough. This also makes the common "NONE" cost a single answer
            if (answer.candidate().equals(NONE) || i > 0 && !answer.candidate().equals(answers.getFirst().candidate())) {
                return Optional.empty();
            }
            answers.add(answer);
        }
        return Optional.of(new Suggestion(candidate(answers.getFirst(), candidates), CONFIDENCE,
                readable(answers.getFirst().analysis(), candidates), model));
    }

    /**
     * Small models do not know "SABESP" and "IBEW". Code sees that the letters fit, and that only one candidate has them, so
     * the model is not asked.
     */
    public Optional<Suggestion> shortForm(String question, List<Item> candidates) {
        Matcher name = NAME.matcher(question);
        return name.find() ? Candidates.abbreviated(name.group(1), candidates).map(item -> new Suggestion(item, CONFIDENCE,
                "One of the names is the short form of the other: %s and %s.".formatted(name.group(1), item.name()), SHORT_FORM)) : Optional.empty();
    }

    /** The model speaks of "candidate C1". People only see the company, so its name has to stand there. */
    private static String readable(String reason, List<Item> candidates) {
        return LABEL.matcher(reason).replaceAll(label -> {
            int index = Integer.parseInt(label.group("number")) - 1;
            if (index < 0 || index >= candidates.size()) {
                return Matcher.quoteReplacement(label.group());
            }
            String open = Objects.requireNonNullElse(label.group("open"), "");
            String close = Objects.requireNonNullElse(label.group("close"), "");
            String after = Objects.requireNonNullElse(label.group("after"), "");
            if (!open.isEmpty() && !close.isEmpty()) {
                return after; // 'Becker' (C1)
            }
            String name = Objects.requireNonNullElse(candidates.get(index).name(), "the item without a name");
            boolean nameFollows = reason.substring(label.end()).replaceFirst("^['\"]", "").startsWith(name);
            // candidate C1, 'Becker'. A bracket around more than the label stays: (C1 or C2)
            return Matcher.quoteReplacement(nameFollows && close.isEmpty() ? open : open + name + close + after);
        });
    }

    /** The answer of the model; the fields are generated in alphabetical order, so it thinks before it chooses. */
    record Answer(String analysis, String candidate) {
        static final Answer UNUSABLE = new Answer("", NONE);
    }

    /** The answer to the question, or "NONE" if it does not stand the check. */
    Answer choose(String question, List<Item> candidates, int sample) {
        List<String> choices = new ArrayList<>(ids(candidates.size()));
        choices.add(NONE);
        Answer answer = ask(instructions, question, sample, 200, Answer.class, Map.of(
                "analysis", Map.of("type", "string", "maxLength", 200),
                "candidate", Map.of("type", "string", "enum", choices)))
                .filter(given -> choices.contains(given.candidate())).orElse(Answer.UNUSABLE);
        Matcher name = NAME.matcher(question);
        if (answer.candidate().equals(NONE) || !name.find()) {
            return answer;
        }
        Item chosen = candidate(answer, candidates);
        return Candidates.sameName(name.group(1), chosen, candidates)
                || sameCompany(name.group(1), chosen, candidates, sample) ? answer
                : new Answer("Not the same company in the check: " + answer.analysis(), NONE);
    }

    private boolean sameCompany(String name, Item chosen, List<Item> candidates, int sample) {
        String names = "Bank statement: %s\nLedger: %s".formatted(name,
                cell(Candidates.withoutCommonWords(chosen.name(), candidates)));
        return ask(checkInstructions, names, sample, 150, Check.class, Map.of(
                "bank", Map.of("type", "string", "maxLength", 100),
                "ledger", Map.of("type", "string", "maxLength", 100),
                "same", Map.of("type", "string", "enum", List.of("YES", "NO"))))
                .filter(check -> "YES".equals(check.same())).isPresent();
    }

    /** First the model says who the two are, then it decides. */
    record Check(String bank, String ledger, String same) {
    }

    /**
     * @param fields of the answer. The server enforces them, so the model cannot name anything it was not given
     * @return empty if the answer cannot be used
     */
    private <T> Optional<T> ask(String system, String question, int sample, int length, Class<T> type, Map<String, Object> fields) {
        var options = OllamaChatOptions.builder()
                .model(model)
                .temperature(sample == 0 ? 0 : 0.7)
                .seed(sample)
                .numPredict(length)
                .disableThinking()
                .outputSchema(json.writeValueAsString(Map.of("type", "object",
                        "properties", new TreeMap<>(fields), "required", fields.keySet().stream().sorted().toList())))
                .build();
        Generation answer = chat.call(new Prompt(List.of(new SystemMessage(system), new UserMessage(question)), options)).getResult();
        if (answer == null || answer.getOutput().getText() == null) {
            log.warn("Empty answer of {}", model);
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(json.readValue(answer.getOutput().getText(), type));
        } catch (JacksonException | IllegalArgumentException e) {
            log.warn("Unusable answer of {}: {}", model, e.getMessage());
            return Optional.empty();
        }
    }

    private static List<String> ids(int candidates) {
        return IntStream.rangeClosed(1, candidates).mapToObj(i -> "C" + i).toList();
    }

    private static Item candidate(Answer answer, List<Item> candidates) {
        return candidates.get(ids(candidates.size()).indexOf(answer.candidate()));
    }

    /** Part of the key of cached answers: other instructions, other answers. */
    public String instructions() {
        return instructions + checkInstructions;
    }

    /**
     * Amounts and dates are left out on purpose. They fit for every candidate, see
     * {@link com.finops.worker.matching.Candidates}, and models take an equal amount as a proof.
     */
    public static String question(Item bank, List<Item> candidates, List<PastDecision> past) {
        String words = textOf(bank);
        boolean named = bank.name() != null && !bank.name().isBlank();
        // Without the line if it is empty: "Text: -" was taken as a sign that something does not fit
        StringBuilder text = new StringBuilder("Payment\nName: %s\n".formatted(
                cell(Candidates.withoutCommonWords(bank.name(), candidates))))
                .append(named && words.isBlank() ? "" : "Text: %s\n".formatted(cell(words)));
        if (!past.isEmpty()) {
            text.append("\nEarlier decisions for this name\n");
            past.forEach(decision -> text.append("- it %s %s (%d times)\n".formatted(
                    decision.confirmed() ? "was" : "was not", cell(decision.ledgerName()), decision.count())));
        }
        text.append("\nCandidates\n");
        for (int i = 0; i < candidates.size(); i++) {
            Item item = candidates.get(i);
            text.append("C%d: %s, invoice %s\n".formatted(i + 1,
                    cell(Candidates.withoutCommonWords(item.name(), candidates)), cell(item.reference())));
        }
        return text.toString();
    }

    /**
     * If there is a name, the text adds nothing but the number of an invoice. Its other words are left out:
     * an order that the model does not see cannot be followed.
     */
    private static String textOf(Item bank) {
        String text = Stream.of(bank.reference(), bank.description()).filter(Objects::nonNull).collect(Collectors.joining(" "));
        return bank.name() == null || bank.name().isBlank() ? text
                : NUMBER.matcher(text).results().map(MatchResult::group).collect(Collectors.joining(" "));
    }

    /** The text of a file must not be able to add lines or fill the whole question. */
    private static String cell(String text) {
        if (text == null || text.isBlank()) {
            return "-";
        }
        String clean = text.replaceAll("[\\p{Cntrl}\\p{Cf}\\s]+", " ").strip();
        return clean.length() > MAX_CELL ? clean.substring(0, MAX_CELL) + "..." : clean;
    }
}
