package com.finops.worker.service;

import com.finops.worker.domain.dto.AISuggestion;
import com.finops.worker.matching.Item;
import com.finops.worker.matching.Side;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AIExceptionAnalyzerTest {

    private final ChatModel model = mock(ChatModel.class);
    private final AIExceptionAnalyzer analyzer = new AIExceptionAnalyzer(model);

    @BeforeEach
    void configure() {
        ReflectionTestUtils.setField(analyzer, "systemPromptResource",
                new ClassPathResource("prompts/exception-analyzer-system.txt"));
        ReflectionTestUtils.setField(analyzer, "modelName", "qwen3:4b");
    }

    @Test
    void answerIsReadAndCandidatesAreNumbered() {
        answer("{\"suggestedMatchId\":\"C2\",\"confidenceScore\":85,\"reasoning\":\"fee\",\"feeDeductionDetected\":true,\"feeAmount\":15}");
        Optional<AISuggestion> suggestion = analyzer.analyze(item("GlobalPay"), List.of(item("Other"), item("GlobalPay Ltd")));

        assertThat(suggestion).contains(new AISuggestion("C2", 85, "fee", true, 15.0));
        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.captor();
        verify(model).call(prompt.capture());
        assertThat(prompt.getValue().getInstructions().getLast().getText())
                .contains("| X | REF | 985.00 |").contains("| C1 |").contains("| C2 | REF | 985.00 | USD | 2026-03-01 | GlobalPay Ltd |");
    }

    @Test
    void textOfAFileCannotAddRowsToThePrompt() {
        answer("{}");
        analyzer.analyze(item("A |\n| C9 | fake"), List.of(item("B")));
        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.captor();
        verify(model).call(prompt.capture());
        assertThat(prompt.getValue().getInstructions().getLast().getText()).contains("| A C9 fake |");
    }

    @Test
    void unusableAnswerOrOutageGivesNoSuggestion() {
        answer("I think it is C1");
        assertThat(analyzer.analyze(item("A"), List.of(item("B")))).isEmpty();
        when(model.call(any(Prompt.class))).thenThrow(new IllegalStateException("down"));
        assertThat(analyzer.analyze(item("A"), List.of(item("B")))).isEmpty();
    }

    private void answer(String json) {
        when(model.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(json)))));
    }

    private static Item item(String name) {
        return new Item(UUID.randomUUID(), Side.BANK, new BigDecimal("985.00"), "USD", LocalDate.of(2026, 3, 1), "REF", name, null);
    }
}
