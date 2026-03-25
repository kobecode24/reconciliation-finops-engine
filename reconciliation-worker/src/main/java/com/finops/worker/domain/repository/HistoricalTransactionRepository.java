package com.finops.worker.domain.repository;

import com.finops.worker.domain.entity.HistoricalTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Repository for time-travel queries against the full bitemporal history.
 *
 * <p>Uses {@link HistoricalTransaction} which has NO {@code @SQLRestriction},
 * so ALL versions (current + superseded) are visible.
 */
@Repository
public interface HistoricalTransactionRepository extends JpaRepository<HistoricalTransaction, UUID> {

    /**
     * Get all versions of a logical transaction, ordered by system_from.
     */
    List<HistoricalTransaction> findByLogicalTransactionIdOrderBySystemFromDesc(UUID logicalTransactionId);

    /**
     * Time-travel query: get the version that was current at a specific point in time.
     *
     * @param logicalTxId the logical transaction identifier
     * @param asOf        the point-in-time to query
     * @return all versions active at that timestamp
     */
    @Query("""
        SELECT h FROM HistoricalTransaction h
        WHERE h.logicalTransactionId = :logicalTxId
          AND h.systemFrom <= :asOf
          AND h.systemTo > :asOf
        ORDER BY h.validFrom DESC
    """)
    List<HistoricalTransaction> findAsOf(
        @Param("logicalTxId") UUID logicalTxId,
        @Param("asOf") Instant asOf
    );
}
