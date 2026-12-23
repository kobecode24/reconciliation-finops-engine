package com.finops.worker.domain.repository;

import com.finops.worker.domain.entity.MatchGroup;
import com.finops.worker.domain.enums.GroupStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface MatchGroupRepository extends JpaRepository<MatchGroup, UUID> {

    int countByRunIdAndStatusIn(UUID runId, Collection<GroupStatus> statuses);

    int countByStatusIn(Collection<GroupStatus> statuses);

    List<MatchGroup> findByStatusAndDiscrepancyFalseAndConfidenceGreaterThanEqual(GroupStatus status, int confidence);
}
