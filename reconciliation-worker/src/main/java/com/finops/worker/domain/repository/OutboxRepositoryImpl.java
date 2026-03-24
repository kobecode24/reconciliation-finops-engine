package com.finops.worker.domain.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.finops.worker.domain.entity.OutboxEvent;
import com.finops.worker.domain.enums.OutboxStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.util.*;

/**
 * Custom Repository Implementation — bypasses Spring Data JPA's {@code @Modifying}
 * trap by executing {@code UPDATE ... RETURNING *} via {@link JdbcTemplate#query}.
 *
 * <p><strong>CRITICAL NAMING CONVENTION:</strong> This class MUST be named exactly
 * {@code OutboxRepositoryImpl} — Spring Data's proxy scanner uses the hardcoded
 * postfix {@code Impl} appended to the BASE repository name ({@code OutboxRepository}).
 * Any other name (e.g., {@code OutboxRepositoryCustomImpl}) causes Spring's IoC
 * container to fail with {@code AbstractMethodError} at runtime.
 *
 * <p><strong>Why JdbcTemplate.query() works:</strong>
 * <ul>
 *   <li>{@code JdbcTemplate.query()} uses JDBC {@code executeQuery()}, which EXPECTS
 *       a {@code ResultSet} — no {@code QUERY_NO_RESULTS} flag is set.</li>
 *   <li>JdbcTemplate does NOT parse SQL keywords — bypasses Hibernate's AST parser.</li>
 *   <li>PostgreSQL executes the CTE + UPDATE + RETURNING and streams tabular data back.</li>
 *   <li>The driver accepts the ResultSet normally — no protocol violation.</li>
 * </ul>
 *
 * <p><strong>Persistence Context Isolation:</strong> Entities returned by JdbcTemplate
 * are born "detached" — never enter Hibernate's First-Level Cache. For the Outbox Relayer,
 * this is ideal: we only read payloads, publish to Kafka, then physically DELETE.
 * No dirty-checking overhead, no cache staleness risk.
 */
@Slf4j
@Repository
@RequiredArgsConstructor
public class OutboxRepositoryImpl implements OutboxRepositoryCustom {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    /**
     * CTE-based atomic claim using {@code JdbcTemplate.query()}.
     *
     * <p>The CTE materializes the lock set (bounded by LIMIT), preventing
     * PostgreSQL's nested loop planner bug from locking unbounded rows.
     * The outer UPDATE marks exactly those rows as IN_PROGRESS, and
     * RETURNING * streams them back as a standard ResultSet.
     *
     * <p>Multiple relay instances can poll concurrently without contention
     * thanks to SKIP LOCKED.
     */
    private static final String CLAIM_SQL = """
            WITH target_batch AS (
                SELECT id FROM outbox_events
                WHERE status = 'PENDING'
                ORDER BY created_at ASC
                LIMIT ?
                FOR UPDATE SKIP LOCKED
            )
            UPDATE outbox_events SET status = 'IN_PROGRESS'
            WHERE id IN (SELECT id FROM target_batch)
            RETURNING *
            """;

    @Override
    public List<OutboxEvent> claimPendingBatch(int limit) {
        return jdbcTemplate.query(CLAIM_SQL, (rs, rowNum) -> mapRow(rs), limit);
    }

    /**
     * Physical DELETE of successfully published events.
     *
     * <p>This uses standard {@code JdbcTemplate.update()} which correctly returns
     * an integer row count — no RETURNING clause, no ResultSet, no protocol violation.
     */
    @Override
    public void physicalDeleteByIds(List<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }

        // Build IN clause with placeholders
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?::uuid"));
        String sql = "DELETE FROM outbox_events WHERE id IN (" + placeholders + ")";

        jdbcTemplate.update(sql, ids.toArray());
    }

    /**
     * Change 38: Archive events to outbox_archive via INSERT INTO ... SELECT.
     *
     * <p>Single SQL statement copies matching rows from outbox_events into
     * outbox_archive with the current timestamp. Executes as one round-trip
     * before the physical DELETE in Phase 3.
     */
    @Override
    public void archiveByIds(List<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }

        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?::uuid"));
        String sql = "INSERT INTO outbox_archive (id, aggregate_type, aggregate_id, event_type, " +
                "payload, status, created_at, sent_at, retry_count, last_error) " +
                "SELECT id, aggregate_type, aggregate_id, event_type, payload, status, " +
                "created_at, sent_at, retry_count, last_error " +
                "FROM outbox_events WHERE id IN (" + placeholders + ")";

        jdbcTemplate.update(sql, ids.toArray());
    }

    /**
     * Maps a single ResultSet row to an {@link OutboxEvent} entity.
     *
     * <p>Manual mapping is required because JdbcTemplate operates outside
     * the JPA Persistence Context — there's no automatic entity hydration.
     * This is intentionally lightweight: no reflection, no proxy generation,
     * no dirty-checking registration.
     */
    @SuppressWarnings("unchecked")
    private OutboxEvent mapRow(ResultSet rs) {
        try {
            OutboxEvent event = new OutboxEvent();
            event.setId(rs.getObject("id", UUID.class));
            event.setAggregateType(rs.getString("aggregate_type"));
            event.setAggregateId(rs.getObject("aggregate_id", UUID.class));
            event.setEventType(rs.getString("event_type"));

            // Parse JSONB payload — PostgreSQL returns it as a PGobject string
            // ObjectMapper injected via constructor (thread-safe for readValue).
            // Avoids creating ~100 heavy ObjectMapper instances per poll cycle.
            String payloadJson = rs.getString("payload");
            if (payloadJson != null) {
                event.setPayload(objectMapper.readValue(payloadJson, Map.class));
            }

            event.setStatus(OutboxStatus.valueOf(rs.getString("status")));
            event.setCreatedAt(rs.getTimestamp("created_at").toInstant());

            java.sql.Timestamp sentAt = rs.getTimestamp("sent_at");
            event.setSentAt(sentAt != null ? sentAt.toInstant() : null);

            event.setRetryCount(rs.getInt("retry_count"));
            event.setLastError(rs.getString("last_error"));

            return event;
        } catch (Exception e) {
            throw new RuntimeException("Failed to map OutboxEvent row", e);
        }
    }
}
