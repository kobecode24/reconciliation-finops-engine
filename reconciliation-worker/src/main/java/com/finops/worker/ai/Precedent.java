package com.finops.worker.ai;

import com.finops.worker.matching.Item;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** If people have decided before who is behind a name, the model does not have to guess. */
public final class Precedent {

    private Precedent() {
    }

    /** @return the candidate, if there is exactly one whose name was confirmed and never refused */
    public static Optional<Suggestion> find(List<Item> candidates, List<PastDecision> past) {
        Map<String, Long> confirmed = past.stream().filter(PastDecision::confirmed)
                .collect(Collectors.toMap(decision -> key(decision.ledgerName()), PastDecision::count, Long::sum));
        past.stream().filter(decision -> !decision.confirmed()).forEach(decision -> confirmed.remove(key(decision.ledgerName())));
        List<Item> known = candidates.stream().filter(item -> confirmed.containsKey(key(item.name()))).toList();
        return known.size() != 1 ? Optional.empty() : Optional.of(new Suggestion(known.getFirst(), MatchAssistant.CONFIDENCE,
                "Payments with this name were matched with %s before (%d times)"
                        .formatted(known.getFirst().name(), confirmed.get(key(known.getFirst().name()))), null));
    }

    private static String key(String name) {
        return name == null ? "" : name.strip().toLowerCase(Locale.ROOT);
    }
}
