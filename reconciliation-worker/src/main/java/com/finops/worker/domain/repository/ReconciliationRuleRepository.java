package com.finops.worker.domain.repository;

import com.finops.worker.domain.entity.ReconciliationRule;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/**
 * Repository for reconciliation matching rules.
 */
public interface ReconciliationRuleRepository extends JpaRepository<ReconciliationRule, UUID> {

    /**
     * Find all enabled rules.
     */
    List<ReconciliationRule> findByEnabledTrue();
}
