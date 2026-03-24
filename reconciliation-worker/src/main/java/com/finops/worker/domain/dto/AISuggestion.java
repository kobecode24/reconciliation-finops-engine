package com.finops.worker.domain.dto;

/**
 * AI response structure for exception analysis.
 *
 * <p>BeanOutputConverter<AISuggestion> generates a DRAFT_2020_12 JSON Schema
 * from this record and passes it via the Ollama API's format parameter
 * (native structured output). NO JSON instructions should appear in the
 * system prompt — they conflict with API-level enforcement.
 *
 * <p><strong>Correction #2:</strong> Schema is enforced at API level via
 * {@code OllamaChatOptions.outputSchema()}, not prompt-based instructions.
 */
public record AISuggestion(
    /** UUID of the suggested matching transaction (or "NONE") */
    String suggestedMatchId,

    /** Confidence score: 0.0 (no match) to 100.0 (certain match) */
    double confidenceScore,

    /** Chain-of-thought reasoning — stored as ai_reasoning for SOX 404 audit trail */
    String reasoning,

    /** Transaction reference of the matched counterpart */
    String matchedTransactionRef,

    /** Whether a wire fee deduction was detected ($985 vs $1000 = $15 fee) */
    boolean feeDeductionDetected,

    /** Amount of the detected fee (null if no fee detected) */
    Double feeAmount
) {}
