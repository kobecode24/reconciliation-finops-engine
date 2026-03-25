package com.finops.worker.service;

import com.finops.worker.domain.dto.AISuggestion;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.ollama.api.ThinkOption;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link AIExceptionAnalyzer} — validates the prompt engineering
 * pipeline, native structured output configuration, and inference parameter
 * tuning for the Qwen3 non-thinking mode.
 *
 * <p><strong>Corrections verified:</strong>
 * <ul>
 *   <li>#2: JSON schema via API-level {@code .outputSchema()}, NOT prompt text</li>
 *   <li>#9: Fail-open — returns Optional.empty() on any AI failure</li>
 *   <li>#13: {@code .disableThinking()} on OllamaChatOptions (NOT /no_think in prompt)</li>
 *   <li>#14: Temperature=0.7, TopP=0.8 — official Qwen3 non-thinking distribution</li>
 * </ul>
 *
 * <p>Uses {@link ArgumentCaptor}&lt;Prompt&gt; to intercept the payload
 * before it reaches the mocked {@link ChatModel#call(Prompt)}, allowing
 * precise assertions on ChatOptions without real HTTP/GPU calls.
 */
@ExtendWith(MockitoExtension.class)
class AIExceptionAnalyzerTest {

    @Mock
    private ChatModel chatModel;

    @Captor
    private ArgumentCaptor<Prompt> promptCaptor;

    private AIExceptionAnalyzer analyzer;

    // Test fixtures
    private Transaction unmatched;
    private List<Transaction> candidates;

    // Valid JSON matching AISuggestion record schema
    private static final String VALID_AI_JSON = """
            {
              "suggestedMatchId": "550e8400-e29b-41d4-a716-446655440000",
              "confidenceScore": 87.5,
              "reasoning": "Amount matches within 2% tolerance, settlement date +2 business days",
              "matchedTransactionRef": "INV-2026-00042",
              "feeDeductionDetected": true,
              "feeAmount": 15.00
            }
            """;

    @BeforeEach
    void setUp() throws Exception {
        analyzer = new AIExceptionAnalyzer(chatModel);

        // Inject @Value fields via reflection (Mockito doesn't process Spring annotations)
        var modelField = AIExceptionAnalyzer.class.getDeclaredField("modelName");
        modelField.setAccessible(true);
        modelField.set(analyzer, "qwen3:4b");

        // Inject @Value temperature/topP fields (Mockito doesn't process Spring @Value)
        var temperatureField = AIExceptionAnalyzer.class.getDeclaredField("temperature");
        temperatureField.setAccessible(true);
        temperatureField.setDouble(analyzer, 0.7);

        var topPField = AIExceptionAnalyzer.class.getDeclaredField("topP");
        topPField.setAccessible(true);
        topPField.setDouble(analyzer, 0.8);

        // System prompt resource — use a simple inline resource
        var promptField = AIExceptionAnalyzer.class.getDeclaredField("systemPromptResource");
        promptField.setAccessible(true);
        promptField.set(analyzer, new org.springframework.core.io.ByteArrayResource(
                "You are a financial reconciliation specialist.".getBytes()));

        // Create test transactions
        unmatched = Transaction.builder()
                .rowId(UUID.randomUUID())
                .sourceType("BANK")
                .transactionRef("SWIFT-2026030100001")
                .counterparty("ACME Corp")
                .amount(new BigDecimal("15000.5000"))
                .transactionDate(LocalDate.of(2026, 3, 1))
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        Transaction candidate = Transaction.builder()
                .rowId(UUID.fromString("550e8400-e29b-41d4-a716-446655440000"))
                .sourceType("ERP")
                .transactionRef("INV-2026-00042")
                .counterparty("Acme Corporation")
                .amount(new BigDecimal("14985.5000"))
                .transactionDate(LocalDate.of(2026, 2, 27))
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        candidates = List.of(candidate);
    }

    // ── Correction #13: Thinking Mode Disabled ────────────────────────

    @Test
    @DisplayName("should set .disableThinking() on OllamaChatOptions (Correction #13)")
    void shouldSetDisableThinkingOnOptions() {
        // Arrange — mock a valid response
        mockSuccessfulResponse(VALID_AI_JSON);

        // Act
        analyzer.analyze(unmatched, candidates);

        // Assert — capture the Prompt and inspect ChatOptions
        verify(chatModel).call(promptCaptor.capture());
        ChatOptions options = promptCaptor.getValue().getOptions();

        assertThat(options).isInstanceOf(OllamaChatOptions.class);
        OllamaChatOptions ollamaOptions = (OllamaChatOptions) options;

        // disableThinking() sets thinkOption to ThinkBoolean.DISABLED
        // getThinkOption() returns the ThinkOption enum value
        assertThat(ollamaOptions.getThinkOption())
                .isNotNull()
                .isEqualTo(ThinkOption.ThinkBoolean.DISABLED);
    }

    // ── Correction #2: Native Structured Output ──────────────────────

    @Test
    @DisplayName("should set .outputSchema() from BeanOutputConverter (Correction #2)")
    void shouldSetOutputSchemaFromBeanConverter() {
        mockSuccessfulResponse(VALID_AI_JSON);

        analyzer.analyze(unmatched, candidates);

        verify(chatModel).call(promptCaptor.capture());
        OllamaChatOptions options = (OllamaChatOptions) promptCaptor.getValue().getOptions();

        // The outputSchema should be populated with a JSON Schema string
        // from BeanOutputConverter<AISuggestion>
        assertThat(options.getOutputSchema()).isNotNull();
        assertThat(options.getOutputSchema()).isNotEmpty();
        assertThat(options.getOutputSchema()).contains("suggestedMatchId");
        assertThat(options.getOutputSchema()).contains("confidenceScore");
        assertThat(options.getOutputSchema()).contains("reasoning");
    }

    @Test
    @DisplayName("should NOT contain JSON formatting instructions in prompt text (Correction #2)")
    void shouldNotContainJsonInstructionsInPrompt() {
        mockSuccessfulResponse(VALID_AI_JSON);

        analyzer.analyze(unmatched, candidates);

        verify(chatModel).call(promptCaptor.capture());
        Prompt prompt = promptCaptor.getValue();

        // Extract all message text content
        String allPromptText = prompt.getInstructions().stream()
                .map(m -> m.getText())
                .reduce("", String::concat)
                .toLowerCase();

        // These legacy instructions should NOT be in the prompt
        assertThat(allPromptText).doesNotContain("json");
        assertThat(allPromptText).doesNotContain("format");
        assertThat(allPromptText).doesNotContain("schema");
        assertThat(allPromptText).doesNotContain("/no_think");
        assertThat(allPromptText).doesNotContain("nothink");
    }

    // ── Correction #14: Qwen3 Non-Thinking Parameters ────────────────

    @Test
    @DisplayName("should set temperature=0.7 for Qwen3 non-thinking distribution (Correction #14)")
    void shouldSetTemperature07() {
        mockSuccessfulResponse(VALID_AI_JSON);

        analyzer.analyze(unmatched, candidates);

        verify(chatModel).call(promptCaptor.capture());
        ChatOptions options = promptCaptor.getValue().getOptions();

        assertThat(options.getTemperature()).isEqualTo(0.7);
    }

    @Test
    @DisplayName("should set topP=0.8 for nucleus sampling (Correction #14)")
    void shouldSetTopP08() {
        mockSuccessfulResponse(VALID_AI_JSON);

        analyzer.analyze(unmatched, candidates);

        verify(chatModel).call(promptCaptor.capture());
        ChatOptions options = promptCaptor.getValue().getOptions();

        assertThat(options.getTopP()).isEqualTo(0.8);
    }

    // ── BeanOutputConverter Round-Trip ────────────────────────────────

    @Test
    @DisplayName("should parse valid JSON into AISuggestion record")
    void shouldParseValidJsonIntoAISuggestion() {
        mockSuccessfulResponse(VALID_AI_JSON);

        Optional<AISuggestion> result = analyzer.analyze(unmatched, candidates);

        assertThat(result).isPresent();
        AISuggestion suggestion = result.get();
        assertThat(suggestion.suggestedMatchId()).isEqualTo("550e8400-e29b-41d4-a716-446655440000");
        assertThat(suggestion.confidenceScore()).isEqualTo(87.5);
        assertThat(suggestion.reasoning()).contains("settlement date");
        assertThat(suggestion.matchedTransactionRef()).isEqualTo("INV-2026-00042");
        assertThat(suggestion.feeDeductionDetected()).isTrue();
        assertThat(suggestion.feeAmount()).isEqualTo(15.00);
    }

    // ── Correction #9: Fail-Open on AI Errors ────────────────────────

    @Test
    @DisplayName("should return Optional.empty() when ChatModel throws (Correction #9)")
    void shouldReturnEmptyOnChatModelException() {
        when(chatModel.call(any(Prompt.class)))
                .thenThrow(new RuntimeException("Ollama GPU OOM: CUDA context corrupted"));

        Optional<AISuggestion> result = analyzer.analyze(unmatched, candidates);

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("should return Optional.empty() on malformed JSON response (Correction #9)")
    void shouldReturnEmptyOnMalformedJson() {
        // Model returns conversational text instead of JSON
        mockSuccessfulResponse("Here is the JSON you requested: {broken json}}");

        Optional<AISuggestion> result = analyzer.analyze(unmatched, candidates);

        assertThat(result).isEmpty();
    }

    // ── Helper Methods ───────────────────────────────────────────────

    /**
     * Configures the mock ChatModel to return a ChatResponse containing
     * the specified JSON string — simulates a successful LLM inference.
     */
    private void mockSuccessfulResponse(String json) {
        AssistantMessage assistantMessage = new AssistantMessage(json);
        Generation generation = new Generation(assistantMessage);
        ChatResponse chatResponse = new ChatResponse(List.of(generation));

        when(chatModel.call(any(Prompt.class))).thenReturn(chatResponse);
    }
}
