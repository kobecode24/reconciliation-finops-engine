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
import java.util.stream.Stream;

public interface TransactionRepository extends JpaRepository<Transaction, UUID> {

    Page<Transaction> findByBatchIdAndSystemTo(UUID batchId, Instant systemTo, Pageable pageable);

    Stream<Transaction> streamByBatchIdAndSystemToOrderByRowNumber(UUID batchId, Instant systemTo);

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
