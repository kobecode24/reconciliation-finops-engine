package com.finops.worker.ai;

import com.finops.worker.matching.Item;

/**
 * @param candidate  one of the candidates the model was given
 * @param confidence 0 to 100, see {@link MatchAssistant}
 * @param reason     in the words of the model
 * @param model      or what decided instead of it, see {@link MatchAssistant#shortForm}. Null for {@link Precedent}
 */
public record Suggestion(Item candidate, int confidence, String reason, String model) {
}
