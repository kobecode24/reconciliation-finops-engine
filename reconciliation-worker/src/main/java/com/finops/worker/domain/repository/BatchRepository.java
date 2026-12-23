package com.finops.worker.domain.repository;

import com.finops.worker.domain.entity.ReconciliationBatch;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.UUID;

public interface BatchRepository extends JpaRepository<ReconciliationBatch, UUID>,
        JpaSpecificationExecutor<ReconciliationBatch> {
}
