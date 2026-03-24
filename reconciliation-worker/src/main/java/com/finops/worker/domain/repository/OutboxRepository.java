package com.finops.worker.domain.repository;

import com.finops.worker.domain.entity.OutboxEvent;
import com.finops.worker.domain.enums.OutboxStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

/**
 * Outbox repository — standard JPA CRUD + custom JDBC operations.
 *
 * <p><strong>Reports 9-10 Fix:</strong> This interface extends both
 * {@link JpaRepository} (for standard CRUD like {@code saveAll()}) and
 * {@link OutboxRepositoryCustom} (for the CTE-based {@code claimPendingBatch}
 * and {@code physicalDeleteByIds}).
 *
 * <p>The custom methods are implemented in {@link OutboxRepositoryImpl} using
 * {@link org.springframework.jdbc.core.JdbcTemplate#query} to bypass the
 * {@code @Modifying} annotation's incompatibility with PostgreSQL's
 * {@code UPDATE ... RETURNING *} syntax.
 *
 * <p><strong>Why @Modifying + RETURNING * crashes (three-layer trap):</strong>
 * <ol>
 *   <li>Layer 1: {@code @Modifying} forces JDBC {@code executeUpdate()} → only allows
 *       void/int return types. {@code List<OutboxEvent>} throws
 *       {@code InvalidDataAccessApiUsageException}.</li>
 *   <li>Layer 2: Removing {@code @Modifying} causes Hibernate's AST parser to detect
 *       the {@code UPDATE} keyword → {@code QueryExecutionRequestException}.</li>
 *   <li>Layer 3: PostgreSQL JDBC driver throws {@code PSQLException: A result was
 *       returned when none was expected} if {@code executeUpdate()} is used with
 *       {@code RETURNING *}.</li>
 * </ol>
 */
@Repository
public interface OutboxRepository extends JpaRepository<OutboxEvent, UUID>, OutboxRepositoryCustom {
    // Standard JPA CRUD methods inherited from JpaRepository (e.g., saveAll, findById).
    // Custom methods (claimPendingBatch, physicalDeleteByIds) inherited from
    // OutboxRepositoryCustom and implemented by OutboxRepositoryImpl via JdbcTemplate.

    /**
     * Change 31: Non-transactional idle-state probe.
     *
     * <p>Spring Data auto-generates: {@code SELECT count(*) FROM outbox_events WHERE status = ?}
     * This hits the partial index {@code idx_outbox_pending} and returns in <1ms.
     * Used by OutboxRelayService to skip TransactionTemplate when the outbox is empty,
     * preventing idle-state connection leaks.
     */
    long countByStatus(OutboxStatus status);
}
