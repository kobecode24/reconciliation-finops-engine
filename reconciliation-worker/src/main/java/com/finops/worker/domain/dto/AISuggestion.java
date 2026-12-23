package com.finops.worker.domain.dto;

/**
 * Answer of the model; its JSON schema is generated from this record.
 *
 * @param suggestedMatchId id of the candidate in the prompt, or NONE
 * @param confidenceScore  0 to 100
 */
public record AISuggestion(
        String suggestedMatchId,
        double confidenceScore,
        String reasoning,
        boolean feeDeductionDetected,
        Double feeAmount
) {
}
