package com.finops.audit.consumer;

import com.finops.audit.domain.entity.AuditLog;
import com.finops.audit.domain.enums.AuditAction;
import com.finops.audit.service.AuditService;
import com.finops.common.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Writes audit events to the log. Anything that cannot be stored throws, and ends up in
 * {@code finops.audit.events-dlt} after the retries: an audit event must never just disappear.
 */
@Component
@RequiredArgsConstructor
public class AuditEventConsumer {

    private final AuditService auditService;

    @KafkaListener(topics = "finops.audit.events")
    public void consume(AuditEvent event) {
        event.requireComplete();
        TenantContext.run(event.tenantId(), () -> auditService.append(AuditLog.builder()
                .tenantId(event.tenantId())
                .eventId(event.eventId())
                .eventType(event.eventType())
                .entityType(event.entityType())
                .entityId(event.entityId())
                .action(event.action())
                .actor(event.actor())
                .previousState(event.previousState())
                .newState(event.newState())
                .metadata(event.metadata())
                .ipAddress(event.ipAddress())
                .traceId(event.traceId())
                .createdAt(event.occurredAt())
                .build()));
    }

    /** The part of an event this service reads. Other fields are for other consumers. */
    public record AuditEvent(
            UUID eventId, String tenantId, String eventType, String entityType, UUID entityId,
            AuditAction action, String actor, Instant occurredAt,
            Map<String, Object> previousState, Map<String, Object> newState, Map<String, Object> metadata,
            String ipAddress, String traceId) {

        public void requireComplete() {
            if (eventId == null || tenantId == null || eventType == null || entityType == null
                    || entityId == null || action == null || actor == null || occurredAt == null) {
                throw new IllegalArgumentException("Incomplete audit event: " + this);
            }
        }
    }
}
