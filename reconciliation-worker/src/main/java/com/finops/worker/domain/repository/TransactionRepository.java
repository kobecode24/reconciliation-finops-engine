package com.finops.worker.domain.repository;

import com.finops.worker.domain.entity.Transaction;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TransactionRepository extends JpaRepository<Transaction, UUID> {

    /** The end of time is part of the text: as a parameter PostgreSQL would not use the index for it. */
    @Query(value = "SELECT * FROM transactions WHERE batch_id = :batchId AND system_to = '9999-12-31T23:59:59Z' ORDER BY row_number",
            countQuery = "SELECT coalesce(total_records, 0) FROM reconciliation_batches WHERE id = :batchId",
            nativeQuery = true)
    Page<Transaction> currentRows(UUID batchId, Pageable pageable);

    List<Transaction> findByRowIdInAndSystemTo(Collection<UUID> rowIds, Instant systemTo);

    Optional<Transaction> findByLogicalTransactionIdAndSystemTo(UUID logicalTransactionId, Instant systemTo);

    List<Transaction> findByLogicalTransactionIdOrderBySystemFromDesc(UUID logicalTransactionId);

    /** The version this system believed in at the given time. */
    @Query("""
            SELECT t FROM Transaction t
            WHERE t.logicalTransactionId = :id AND t.systemFrom <= :time AND t.systemTo > :time""")
    Optional<Transaction> findAsOf(UUID id, Instant time);

    @Query(value = """
            SELECT t.* FROM transactions t JOIN match_group_members m ON m.transaction_id = t.row_id
            WHERE m.group_id = :groupId ORDER BY t.side, t.transaction_date, t.row_id""", nativeQuery = true)
    List<Transaction> findByGroupId(UUID groupId);
}
