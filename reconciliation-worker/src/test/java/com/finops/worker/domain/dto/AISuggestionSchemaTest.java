package com.finops.worker.domain.dto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.converter.BeanOutputConverter;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for the {@link AISuggestion} record — validates the
 * {@link BeanOutputConverter} schema generation and JSON round-trip
 * deserialization without any mocks.
 *
 * <p>These tests verify that the Spring AI framework correctly generates
 * a DRAFT_2020_12 JSON Schema from the Java record, which is then used
 * for native structured output enforcement at the Ollama API level.
 */
class AISuggestionSchemaTest {

    @Test
    @DisplayName("should generate a valid JSON Schema from AISuggestion record")
    void shouldGenerateValidJsonSchema() {
        var converter = new BeanOutputConverter<>(AISuggestion.class);
        String schema = converter.getJsonSchema();

        assertThat(schema).isNotNull();
        assertThat(schema).isNotEmpty();
        // Must be valid JSON (starts with { and ends with })
        assertThat(schema.trim()).startsWith("{");
        assertThat(schema.trim()).endsWith("}");
    }

    @Test
    @DisplayName("should contain all 6 AISuggestion fields in the generated schema")
    void shouldContainAllFieldsInSchema() {
        var converter = new BeanOutputConverter<>(AISuggestion.class);
        String schema = converter.getJsonSchema();

        assertThat(schema).contains("suggestedMatchId");
        assertThat(schema).contains("confidenceScore");
        assertThat(schema).contains("reasoning");
        assertThat(schema).contains("matchedTransactionRef");
        assertThat(schema).contains("feeDeductionDetected");
        assertThat(schema).contains("feeAmount");
    }

    @Test
    @DisplayName("should deserialize valid JSON into AISuggestion record (round-trip)")
    void shouldDeserializeValidJson() {
        var converter = new BeanOutputConverter<>(AISuggestion.class);

        String json = """
                {
                  "suggestedMatchId": "550e8400-e29b-41d4-a716-446655440000",
                  "confidenceScore": 92.3,
                  "reasoning": "Exact amount match with 1-day settlement delay",
                  "matchedTransactionRef": "INV-2026-00099",
                  "feeDeductionDetected": false,
                  "feeAmount": null
                }
                """;

        AISuggestion result = converter.convert(json);

        assertThat(result).isNotNull();
        assertThat(result.suggestedMatchId()).isEqualTo("550e8400-e29b-41d4-a716-446655440000");
        assertThat(result.confidenceScore()).isEqualTo(92.3);
        assertThat(result.reasoning()).contains("settlement delay");
        assertThat(result.matchedTransactionRef()).isEqualTo("INV-2026-00099");
        assertThat(result.feeDeductionDetected()).isFalse();
        assertThat(result.feeAmount()).isNull();
    }
}
