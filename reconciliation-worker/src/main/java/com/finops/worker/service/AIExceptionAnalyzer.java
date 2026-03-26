package com.finops.worker.service;

import com.finops.worker.domain.dto.AISuggestion;
import com.finops.worker.domain.entity.Transaction;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Core AI service — analyzes unmatched transactions to find potential matches.
 *
 * <p><strong>Corrections applied:</strong>
 * <ul>
 *   <li><strong>#2:</strong> JSON schema enforced at API level via {@code .outputSchema()},
 *       NOT in prompt text.</li>
 *   <li><strong>#9:</strong> Defensive try-catch — NEVER crashes the pipeline on AI failure.</li>
 *   <li><strong>#13:</strong> No {@code /no_think} in prompt — uses {@code .disableThinking()}
 *       on {@code OllamaChatOptions} builder (API-level hard switch).</li>
 *   <li><strong>#14:</strong> Temperature 0.7 — official Qwen3 non-thinking training distribution.</li>
 * </ul>
 *
 * <p>Only activated when {@code reconciliation.ai.enabled=true}.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "reconciliation.ai.enabled", havingValue = "true")
public class AIExceptionAnalyzer {

    private final ChatModel chatModel;

    @Value("classpath:prompts/exception-analyzer-system.txt")
    private Resource systemPromptResource;

    @Value("${spring.ai.ollama.chat.model:qwen3:4b}")
    private String modelName;

    @Value("${spring.ai.ollama.chat.options.temperature:0.7}")
    private double temperature;

    @Value("${spring.ai.ollama.chat.options.top-p:0.8}")
    private double topP;

    public AIExceptionAnalyzer(ChatModel chatModel) {
        this.chatModel = chatModel;
    }

    /**
     * Analyzes an unmatched transaction against a list of candidates using AI.
     *
     * @param unmatched   the unmatched transaction to analyze
     * @param candidates  potential matching candidates
     * @return AI suggestion wrapped in Optional, or empty on failure (fail-open)
     */
    public Optional<AISuggestion> analyze(Transaction unmatched, List<Transaction> candidates) {
        try {
            var converter = new BeanOutputConverter<>(AISuggestion.class);

            // Correction #2: Schema via API, NOT prompt text
            // Correction #13: .disableThinking() — API-level hard switch (NOT /no_think in prompt)
            // Correction #14: temp=0.7 — official Qwen3 non-thinking training distribution
            var options = OllamaChatOptions.builder()
                    .model(modelName)
                    .temperature(temperature)
                    .topP(topP)
                    .disableThinking()
                    .outputSchema(converter.getJsonSchema())
                    .build();

            // Clean prompt — NO /no_think, NO JSON instructions (Correction #13)
            String userPrompt = buildUserPrompt(unmatched, candidates);
            Prompt prompt = new Prompt(List.of(
                    new SystemMessage(loadSystemPrompt()),
                    new UserMessage(userPrompt)      // Clean text only — no CLI directives
            ), options);

            ChatResponse response = chatModel.call(prompt);
            String json = response.getResult().getOutput().getText();

            log.debug("AI raw response for tx={}: {}", unmatched.getRowId(), json);

            // Correction #9: Defensive deserialization
            AISuggestion suggestion = converter.convert(json);
            return Optional.ofNullable(suggestion);

        } catch (Exception e) {
            // Correction #9: NEVER crash the pipeline on AI failure
            log.warn("AI analysis failed for tx={}: {}. Fail-open: transaction remains UNMATCHED.",
                     unmatched.getRowId(), e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Builds the user prompt with transaction details formatted as a table.
     * No JSON formatting instructions — schema is enforced at API level.
     */
    private String buildUserPrompt(Transaction unmatched, List<Transaction> candidates) {
        StringBuilder sb = new StringBuilder();
        sb.append("## UNMATCHED TRANSACTION\n");
        sb.append(String.format("| Ref: %s | Amount: %s %s | Date: %s | Counterparty: %s | Description: %s |\n",
                unmatched.getTransactionRef(),
                unmatched.getAmount(),
                unmatched.getCurrency(),
                unmatched.getTransactionDate(),
                unmatched.getCounterparty(),
                unmatched.getDescription()));

        sb.append("\n## CANDIDATE MATCHES\n");
        sb.append("| Ref | Amount | Currency | Date | Counterparty | Source |\n");
        sb.append("|-----|--------|----------|------|--------------|--------|\n");

        // Limit candidates to 20 to prevent context window overflow
        List<Transaction> limited = candidates.stream()
                .limit(20)
                .collect(Collectors.toList());

        for (Transaction c : limited) {
            sb.append(String.format("| %s | %s | %s | %s | %s | %s |\n",
                    c.getTransactionRef(),
                    c.getAmount(),
                    c.getCurrency(),
                    c.getTransactionDate(),
                    c.getCounterparty(),
                    c.getSourceType()));
        }

        return sb.toString();
    }

    /**
     * Loads the system prompt from classpath resource.
     * NO JSON formatting instructions allowed — Correction #2.
     */
    private String loadSystemPrompt() {
        try {
            return systemPromptResource.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.error("Failed to load system prompt, using fallback", e);
            return "You are a financial reconciliation specialist. Analyze UNMATCHED transactions and find matches.";
        }
    }
}
