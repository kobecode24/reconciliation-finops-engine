package com.finops.worker.domain.repository;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.enums.BatchStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface BatchRepository extends JpaRepository<ReconciliationBatch, UUID> {

    List<ReconciliationBatch> findByUploadedByOrderByCreatedAtDesc(String uploadedBy);

    List<ReconciliationBatch> findByStatusOrderByCreatedAtAsc(BatchStatus status);

    long countByStatus(BatchStatus status);

    // ── Aggregate queries for dashboard stats ────────────────────
    // COALESCE ensures 0 is returned on empty tables (Day Zero safety).
    // Primitive `long` return type is safe because COALESCE guarantees non-null.

    @Query("SELECT COALESCE(SUM(b.matchedRecords), 0) FROM ReconciliationBatch b WHERE b.status = 'COMPLETED'")
    long sumMatchedRecords();

    @Query("SELECT COALESCE(SUM(b.totalRecords), 0) FROM ReconciliationBatch b WHERE b.status = 'COMPLETED'")
    long sumTotalRecords();

    @Query("SELECT COALESCE(SUM(b.discrepancies), 0) FROM ReconciliationBatch b")
    long sumDiscrepancies();
}
