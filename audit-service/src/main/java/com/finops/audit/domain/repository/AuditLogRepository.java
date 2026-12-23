package com.finops.audit.domain.repository;

import com.finops.audit.domain.entity.AuditLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.repository.Repository;

import java.util.UUID;

/** Deliberately without update and delete methods. */
public interface AuditLogRepository extends Repository<AuditLog, UUID> {

    Page<AuditLog> findAll(Specification<AuditLog> filter, Pageable pageable);
}
