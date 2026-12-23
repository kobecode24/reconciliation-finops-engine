package com.finops.worker.service;

import com.finops.worker.matching.RuleSet;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The matching rules of a tenant. A change adds a version; versions are never overwritten. */
@Service
@RequiredArgsConstructor
public class RuleService {

    private static final RuleVersion DEFAULT =
            new RuleVersion(0, RuleSet.DEFAULT, "Default rules", EventPublisher.SYSTEM, null);

    private final JdbcClient jdbc;
    private final JsonMapper jsonMapper;
    private final EventPublisher events;

    public RuleVersion current() {
        return jdbc.sql("SELECT * FROM rule_versions ORDER BY version DESC LIMIT 1")
                .query(this::map).optional().orElse(DEFAULT);
    }

    /** Newest first. */
    public List<RuleVersion> history() {
        List<RuleVersion> versions = new ArrayList<>(
                jdbc.sql("SELECT * FROM rule_versions ORDER BY version DESC").query(this::map).list());
        versions.add(DEFAULT);
        return versions;
    }

    /** @param basedOn the version the user started from, so that nobody overwrites a change unseen */
    @Transactional
    public RuleVersion change(RuleSet rules, String comment, int basedOn, String user) {
        RuleVersion before = current();
        if (before.version() != basedOn) {
            throw new ConflictException("The rules were changed in the meantime. Reload and try again");
        }
        int version = before.version() + 1;
        try {
            jdbc.sql("""
                            INSERT INTO rule_versions (version, rules, comment, created_by)
                            VALUES (:version, :rules::jsonb, :comment, :user)""")
                    .param("version", version)
                    .param("rules", jsonMapper.writeValueAsString(rules))
                    .param("comment", comment)
                    .param("user", user)
                    .update();
        } catch (DuplicateKeyException e) {
            throw new ConflictException("The rules were changed in the meantime. Reload and try again");
        }
        events.audit("RULES_CHANGED", EventPublisher.Action.UPDATE, "RuleSet", new UUID(0, version), user,
                Map.of("version", before.version(), "rules", before.rules()),
                Map.of("version", version, "rules", rules, "comment", comment));
        return current();
    }

    private RuleVersion map(ResultSet rs, int row) throws SQLException {
        return new RuleVersion(rs.getInt("version"), jsonMapper.readValue(rs.getString("rules"), RuleSet.class),
                rs.getString("comment"), rs.getString("created_by"), rs.getTimestamp("created_at").toInstant());
    }

    /** @param createdAt null for the built-in default */
    public record RuleVersion(int version, RuleSet rules, String comment, String createdBy, Instant createdAt) {
    }
}
