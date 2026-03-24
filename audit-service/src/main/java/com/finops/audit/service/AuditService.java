package com.finops.audit.service;

import com.finops.audit.domain.entity.AuditLog;
import com.finops.audit.domain.enums.AuditAction;
import com.finops.audit.domain.repository.AuditLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

/**
 * Audit business logic — creates immutable audit records from Kafka events.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {

    private final AuditLogRepository auditLogRepository;

    /**
     * Creates an immutable audit log entry from a Kafka event payload.
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public AuditLog createAuditEntry(Map<String, Object> eventPayload) {
        AuditLog entry = AuditLog.builder()
                .eventType(getString(eventPayload, "eventType", "UNKNOWN"))
                .entityType(getString(eventPayload, "entityType", "UNKNOWN"))
                .entityId(getUUID(eventPayload, "entityId"))
                .action(getAction(eventPayload, "action"))
                .actor(getString(eventPayload, "actor", "system"))
                .previousState((Map<String, Object>) eventPayload.get("previousState"))
                .newState((Map<String, Object>) eventPayload.get("newState"))
                .metadata((Map<String, Object>) eventPayload.get("metadata"))
                .ipAddress(getString(eventPayload, "ipAddress", null))
                .traceId(getString(eventPayload, "traceId", null))
                .spanId(getString(eventPayload, "spanId", null))
                .build();

        AuditLog saved = auditLogRepository.save(entry);
        log.info("Audit entry created: id={}, type={}, entity={}/{}",
                saved.getId(), saved.getEventType(), saved.getEntityType(), saved.getEntityId());
        return saved;
    }

    /**
     * Query audit trail by entity.
     */
    @Transactional(readOnly = true)
    public Page<AuditLog> findByEntity(String entityType, UUID entityId, Pageable pageable) {
        return auditLogRepository.findByEntityTypeAndEntityIdOrderByCreatedAtDesc(
                entityType, entityId, pageable);
    }

    /**
     * Query audit trail by actor.
     */
    @Transactional(readOnly = true)
    public Page<AuditLog> findByActor(String actor, Pageable pageable) {
        return auditLogRepository.findByActorOrderByCreatedAtDesc(actor, pageable);
    }

    /**
     * Paginated listing of all audit entries (for dashboard overview).
     */
    @Transactional(readOnly = true)
    public Page<AuditLog> findAll(Pageable pageable) {
        return auditLogRepository.findAll(pageable);
    }

    private String getString(Map<String, Object> map, String key, String defaultValue) {
        Object value = map.get(key);
        return value != null ? value.toString() : defaultValue;
    }

    private UUID getUUID(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (value == null) return UUID.randomUUID();
        return value instanceof UUID ? (UUID) value : UUID.fromString(value.toString());
    }

    private AuditAction getAction(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (value == null) return AuditAction.CREATE;
        try {
            return AuditAction.valueOf(value.toString());
        } catch (IllegalArgumentException e) {
            return AuditAction.CREATE;
        }
    }
}
