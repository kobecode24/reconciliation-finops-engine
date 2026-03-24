package com.finops.worker.domain.repository;

import com.finops.worker.domain.entity.OutboxEvent;

import java.util.List;
import java.util.UUID;

/**
 * Custom repository fragment for outbox operations requiring raw JDBC execution.
 *
 * <p><strong>Why this exists (Reports 9-10):</strong> Spring Data JPA's {@code @Modifying}
 * annotation forces execution through JDBC {@code executeUpdate()}, which can only return
 * {@code void}, {@code int}, or {@code Integer}. Returning {@code List<OutboxEvent>} from
 * a {@code @Modifying @Query} throws {@code InvalidDataAccessApiUsageException} at runtime.
 * Removing {@code @Modifying} causes Hibernate's AST parser to detect the {@code UPDATE}
 * keyword and throw {@code QueryExecutionRequestException: Not supported for DML operations}.
 *
 * <p>The fix: bypass the JPA proxy entirely using {@link org.springframework.jdbc.core.JdbcTemplate}
 * within a Custom Repository Implementation, which safely executes
 * {@code UPDATE ... RETURNING *} via JDBC {@code executeQuery()}.
 *
 * @see OutboxRepositoryImpl the mandatory implementation class
 */
public interface OutboxRepositoryCustom {

    /**
     * CTE-based claim: atomically selects, locks, mutates, and returns pending events.
     *
     * <p>Uses PostgreSQL's {@code WITH ... FOR UPDATE SKIP LOCKED} pattern combined
     * with {@code UPDATE ... RETURNING *} to achieve a single-round-trip atomic claim.
     *
     * @param limit maximum number of events to claim in this batch
     * @return the claimed events with status already set to IN_PROGRESS
     */
    List<OutboxEvent> claimPendingBatch(int limit);

    /**
     * Physical DELETE of successfully published events.
     *
     * <p>Keeps the operational outbox_events table small (only pending rows).
     * Prevents autovacuum starvation from dead tuple bloat and statistics skewing.
     *
     * @param ids UUIDs of events to physically delete
     */
    void physicalDeleteByIds(List<UUID> ids);

    /**
     * Change 38: Archive events to outbox_archive table before physical DELETE.
     *
     * <p>Copies event data (payload, status, timestamps) to the outbox_archive table
     * for compliance audit trails. INSERT INTO ... SELECT pattern — single round-trip.
     *
     * @param ids UUIDs of events to archive
     */
    void archiveByIds(List<UUID> ids);
}
