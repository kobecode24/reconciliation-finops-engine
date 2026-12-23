package com.finops.worker.domain.repository;

import com.finops.worker.domain.entity.Break;
import com.finops.worker.domain.enums.BreakStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface BreakRepository extends JpaRepository<Break, UUID> {

    Optional<Break> findByTransactionIdAndStatus(UUID transactionId, BreakStatus status);
}
