package com.finops.audit.service;

import com.finops.audit.domain.entity.AuditLog;
import com.finops.audit.domain.enums.AuditAction;
import com.finops.audit.domain.repository.AuditLogRepository;
import com.finops.common.tenant.TenantContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {

    private final AuditLogRepository repository;
    private final EntityManager entityManager;
    private final JdbcClient jdbc;

    /**
     * Stores an entry for the current tenant.
     *
     * @return false if the event was already stored
     */
    @Transactional
    public boolean append(AuditLog entry) {
        int isNew = jdbc.sql("INSERT INTO audit_event_ids (event_id) VALUES (:id) ON CONFLICT DO NOTHING")
                .param("id", entry.getEventId())
                .update();
        if (isNew == 0) {
            log.debug("Audit event {} is already stored", entry.getEventId());
            return false;
        }
        entityManager.persist(entry);
        return true;
    }

    @Transactional(readOnly = true)
    public Page<AuditLog> search(Filter filter, Pageable pageable) {
        return repository.findAll((root, query, cb) -> {
            List<Predicate> where = new ArrayList<>();
            if (filter.action() != null) where.add(cb.equal(root.get("action"), filter.action()));
            if (filter.entityType() != null) where.add(cb.equal(root.get("entityType"), filter.entityType()));
            if (filter.entityId() != null) where.add(cb.equal(root.get("entityId"), filter.entityId()));
            if (filter.actor() != null) where.add(cb.equal(root.get("actor"), filter.actor()));
            if (filter.from() != null) {
                where.add(cb.greaterThanOrEqualTo(root.get("createdAt"),
                        filter.from().atStartOfDay(ZoneOffset.UTC).toInstant()));
            }
            if (filter.to() != null) {
                where.add(cb.lessThan(root.get("createdAt"),
                        filter.to().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()));
            }
            return cb.and(where);
        }, pageable);
    }

    /** Recalculates the hash chain of the current tenant. */
    @Transactional(readOnly = true)
    public ChainCheck verifyChain() {
        return jdbc.sql("SELECT row_count, broken_at FROM audit_verify_chain(:tenant)")
                .param("tenant", TenantContext.require())
                .query((rs, n) -> new ChainCheck(rs.getLong("row_count"), rs.getObject("broken_at", Long.class)))
                .single();
    }

    /** All fields are optional; both dates are inclusive and in UTC. */
    public record Filter(AuditAction action, String entityType, UUID entityId, String actor,
                         LocalDate from, LocalDate to) {
    }

    /** @param brokenAt first position that was changed or is missing, null if the chain is intact */
    public record ChainCheck(long rows, Long brokenAt) {
    }
}
