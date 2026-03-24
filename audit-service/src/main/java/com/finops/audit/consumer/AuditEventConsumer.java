package com.finops.audit.consumer;

import com.finops.audit.service.AuditService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Kafka consumer — listens for audit events from the Outbox Relay.
 * Writes immutable audit records to the audit_log table.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuditEventConsumer {

    private final AuditService auditService;

    @KafkaListener(
            topics = "finops.audit.events",
            groupId = "audit-group",
            containerFactory = "kafkaListenerContainerFactory"
    )
    public void consumeAuditEvent(Map<String, Object> eventPayload) {
        log.info("Received audit event: type={}, entityType={}",
                eventPayload.get("eventType"), eventPayload.get("entityType"));

        try {
            auditService.createAuditEntry(eventPayload);
        } catch (Exception e) {
            log.error("Failed to process audit event: {}", e.getMessage(), e);
            // Dead-letter queue handling could be added here
        }
    }
}
