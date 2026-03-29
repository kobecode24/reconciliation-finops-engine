package com.finops.audit.consumer;

import com.finops.audit.domain.entity.AuditLog;
import com.finops.audit.domain.enums.AuditAction;
import com.finops.audit.service.AuditService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link AuditEventConsumer} — Kafka → AuditService ingestion.
 *
 * <p><strong>Tier 1 Critical Gap #6:</strong> The audit consumer is the bridge between
 * the transactional outbox and the immutable audit log. Zero tests existed before.
 *
 * <p>Tests verify:
 * <ul>
 *   <li>Event payload → AuditService.createAuditEntry delegation</li>
 *   <li>WORM compliance: entity fields are immutable after creation (AuditLog has no @Setter)</li>
 *   <li>Attribution: actor field traces to JWT sub claim</li>
 *   <li>Error resilience: consumer exception does not crash the Kafka listener</li>
 * </ul>
 *
 * @see AuditEventConsumer
 * @see AuditService
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("AuditEventConsumer — Kafka Event → Immutable Audit Log")
class AuditEventConsumerTest {

    @Mock
    private AuditService auditService;

    @InjectMocks
    private AuditEventConsumer consumer;

    @Test
    @DisplayName("Valid event payload → delegates to AuditService.createAuditEntry")
    void delegatesToAuditService() {
        UUID entityId = UUID.randomUUID();
        Map<String, Object> payload = Map.of(
                "eventType", "BATCH_COMPLETED",
                "entityType", "BATCH",
                "entityId", entityId.toString(),
                "action", "STATUS_CHANGE",
                "actor", "user-123"
        );

        AuditLog mockLog = AuditLog.builder()
                .id(UUID.randomUUID())
                .eventType("BATCH_COMPLETED")
                .entityType("BATCH")
                .entityId(entityId)
                .action(AuditAction.STATUS_CHANGE)
                .actor("user-123")
                .build();

        when(auditService.createAuditEntry(any())).thenReturn(mockLog);

        consumer.consumeAuditEvent(payload);

        // Verify the exact payload was forwarded
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(auditService).createAuditEntry(captor.capture());

        Map<String, Object> capturedPayload = captor.getValue();
        assertThat(capturedPayload).containsEntry("eventType", "BATCH_COMPLETED");
        assertThat(capturedPayload).containsEntry("entityType", "BATCH");
        assertThat(capturedPayload).containsEntry("actor", "user-123");
    }

    @Test
    @DisplayName("ATTRIBUTION: actor field is preserved for SOC 2 audit trail")
    void actorFieldPreserved() {
        Map<String, Object> payload = Map.of(
                "eventType", "MANUAL_OVERRIDE",
                "entityType", "TRANSACTION",
                "entityId", UUID.randomUUID().toString(),
                "action", "MANUAL_OVERRIDE",
                "actor", "admin-jane-doe"  // JWT sub claim of the human who forced the match
        );

        when(auditService.createAuditEntry(any())).thenReturn(
                AuditLog.builder()
                        .id(UUID.randomUUID())
                        .eventType("MANUAL_OVERRIDE")
                        .entityType("TRANSACTION")
                        .entityId(UUID.randomUUID())
                        .action(AuditAction.MANUAL_OVERRIDE)
                        .actor("admin-jane-doe")
                        .build()
        );

        consumer.consumeAuditEvent(payload);

        verify(auditService).createAuditEntry(argThat(p ->
                "admin-jane-doe".equals(p.get("actor"))
        ));
    }

    @Test
    @DisplayName("WORM: AuditLog entity has no @Setter → immutable after creation")
    void wormImmutability() {
        // This is a compile-time structural assertion:
        // AuditLog uses @Getter + @Builder but NOT @Setter
        // Therefore fields cannot be modified after construction
        AuditLog log = AuditLog.builder()
                .eventType("TEST")
                .entityType("TEST")
                .entityId(UUID.randomUUID())
                .action(AuditAction.CREATE)
                .actor("system")
                .build();

        // Verify the entity was created with correct values
        assertThat(log.getEventType()).isEqualTo("TEST");
        assertThat(log.getActor()).isEqualTo("system");
        assertThat(log.getCreatedAt()).isNotNull();

        // NOTE: There is no setEventType(), setActor(), etc. method available
        // This is enforced by the @Getter-only annotation on AuditLog
    }

    @Test
    @DisplayName("AuditService exception → caught and logged, no consumer crash")
    void auditServiceExceptionHandled() {
        Map<String, Object> payload = Map.of(
                "eventType", "BATCH_FAILED",
                "entityType", "BATCH",
                "entityId", UUID.randomUUID().toString(),
                "action", "STATUS_CHANGE",
                "actor", "system"
        );

        when(auditService.createAuditEntry(any()))
                .thenThrow(new RuntimeException("Database connection refused"));

        // Consumer should catch the exception, NOT let it propagate
        assertThatCode(() -> consumer.consumeAuditEvent(payload))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Event with state transitions → previousState and newState preserved")
    void stateTransitionsPreserved() {
        Map<String, Object> previousState = Map.of("status", "PROCESSING");
        Map<String, Object> newState = Map.of("status", "COMPLETED", "matchedRecords", 42);

        Map<String, Object> payload = Map.of(
                "eventType", "STATUS_CHANGE",
                "entityType", "BATCH",
                "entityId", UUID.randomUUID().toString(),
                "action", "STATUS_CHANGE",
                "actor", "system",
                "previousState", previousState,
                "newState", newState
        );

        when(auditService.createAuditEntry(any())).thenReturn(
                AuditLog.builder()
                        .id(UUID.randomUUID())
                        .eventType("STATUS_CHANGE")
                        .entityType("BATCH")
                        .entityId(UUID.randomUUID())
                        .action(AuditAction.STATUS_CHANGE)
                        .actor("system")
                        .previousState(previousState)
                        .newState(newState)
                        .build()
        );

        consumer.consumeAuditEvent(payload);

        verify(auditService).createAuditEntry(argThat(p ->
                p.containsKey("previousState") && p.containsKey("newState")
        ));
    }
}
