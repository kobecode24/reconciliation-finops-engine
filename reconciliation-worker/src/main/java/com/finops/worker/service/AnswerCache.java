package com.finops.worker.service;

import com.finops.worker.ai.Suggestion;
import com.finops.worker.matching.Item;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Answers the model has given before. An open item is part of every run until it is settled, and
 * most of the time nothing around it has changed.
 */
@Component
@RequiredArgsConstructor
class AnswerCache {

    private final JdbcClient jdbc;

    /** @param candidate null if the model suggested nothing */
    record Answer(UUID candidate, Integer confidence, String reason) {

        /** The same rows, imported a second time, make the same question, but the partner has another id then. */
        boolean isAbout(List<Item> candidates) {
            return candidate == null || candidates.stream().anyMatch(item -> item.id().equals(candidate));
        }

        Optional<Suggestion> suggestion(List<Item> candidates, String model) {
            return candidates.stream().filter(item -> item.id().equals(candidate)).findFirst()
                    .map(item -> new Suggestion(item, confidence, reason, model));
        }
    }

    Optional<Answer> find(String question, String model) {
        return jdbc.sql("SELECT candidate, confidence, reason FROM ai_answers WHERE question = :question AND model = :model")
                .param("question", sha256(question)).param("model", model)
                .query((rs, row) -> new Answer(rs.getObject(1, UUID.class), (Integer) rs.getObject(2), rs.getString(3)))
                .optional();
    }

    void store(String question, String model, Optional<Suggestion> suggestion) {
        jdbc.sql("DELETE FROM ai_answers WHERE question = :question AND model = :model") // one about other rows
                .param("question", sha256(question)).param("model", model).update();
        jdbc.sql("""
                        INSERT INTO ai_answers (question, model, candidate, confidence, reason)
                        VALUES (:question, :model, :candidate, :confidence, :reason) ON CONFLICT DO NOTHING""")
                .param("question", sha256(question)).param("model", model)
                .param("candidate", suggestion.map(s -> s.candidate().id()).orElse(null))
                .param("confidence", suggestion.map(Suggestion::confidence).orElse(null))
                .param("reason", suggestion.map(Suggestion::reason).orElse(null))
                .update();
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
