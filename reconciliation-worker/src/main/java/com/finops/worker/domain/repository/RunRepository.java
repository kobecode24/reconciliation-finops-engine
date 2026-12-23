package com.finops.worker.domain.repository;

import com.finops.worker.domain.entity.ReconciliationRun;
import com.finops.worker.domain.enums.RunStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface RunRepository extends JpaRepository<ReconciliationRun, UUID> {

    boolean existsByAccountIdAndStatus(UUID accountId, RunStatus status);

    Optional<ReconciliationRun> findByBatchId(UUID batchId);
}
