package com.finops.worker.ai;

import com.finops.worker.matching.Item;

/**
 * @param candidate  one of the candidates the model was given
 * @param confidence 0 to 100, see {@link MatchAssistant}
 * @param reason     in the words of the model
 * @param model      null if it was not asked, see {@link Precedent}
 */
public record Suggestion(Item candidate, int confidence, String reason, String model) {
}
