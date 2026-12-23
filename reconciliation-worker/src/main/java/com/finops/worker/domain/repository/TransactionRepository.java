package com.finops.worker.domain.repository;

import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface TransactionRepository extends JpaRepository<Transaction, UUID> {

    List<Transaction> findByBatchId(UUID batchId);

    Page<Transaction> findByBatchId(UUID batchId, Pageable pageable);

    List<Transaction> findByBatchIdAndMatchStatus(UUID batchId, MatchStatus status);

    List<Transaction> findByBatchIdAndMatchStatusIn(UUID batchId, Collection<MatchStatus> statuses);

    /**
     * Find potential matches: same amount, same date, opposite source type.
     * Used by the matching engine for exact-match reconciliation.
     */
    List<Transaction> findByAmountAndTransactionDateAndSourceTypeNot(
            BigDecimal amount, LocalDate transactionDate, String sourceType);

    long countByBatchIdAndMatchStatus(UUID batchId, MatchStatus matchStatus);

    // ── HITL Review Queries (Phase 1) ─────────────────────────────

    /** Paginated list of transactions by match status — used for HITL review queue */
    Page<Transaction> findByMatchStatus(MatchStatus status, Pageable pageable);

    /** Count transactions by match status — used for dashboard KPIs */
    long countByMatchStatus(MatchStatus status);

    /**
     * Find top-N unmatched transactions above a materiality threshold,
     * sorted by amount descending for AI analysis prioritization.
     *
     * <p><strong>Correction #8:</strong> Minimum materiality threshold filters out
     * low-value transactions where AI cost exceeds potential recovery value.
     */
    @Query("SELECT t FROM Transaction t WHERE t.batch.id = :batchId " +
           "AND t.matchStatus = 'UNMATCHED' AND t.amount >= :minAmount " +
           "ORDER BY t.amount DESC")
    List<Transaction> findTopUnmatchedByAmount(
            @Param("batchId") UUID batchId,
            @Param("minAmount") BigDecimal minAmount,
            Pageable pageable);
}
