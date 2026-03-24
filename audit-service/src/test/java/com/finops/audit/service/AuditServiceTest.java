package com.finops.audit.service;

import com.finops.audit.domain.entity.AuditLog;
import com.finops.audit.domain.enums.AuditAction;
import com.finops.audit.domain.repository.AuditLogRepository;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for AuditService — verifies audit entry creation from event payloads.
 */
@ExtendWith(MockitoExtension.class)
class AuditServiceTest {

    @Mock
    private AuditLogRepository auditLogRepository;

    @InjectMocks
    private AuditService auditService;

    @Test
    @DisplayName("should create audit entry from valid event payload")
    void shouldCreateAuditEntry() {
        UUID entityId = UUID.randomUUID();
        Map<String, Object> payload = Map.of(
                "eventType", "BATCH_COMPLETED",
                "entityType", "ReconciliationBatch",
                "entityId", entityId.toString(),
                "action", "STATUS_CHANGE",
                "actor", "system",
                "traceId", "abc123def456"
        );

        when(auditLogRepository.save(any(AuditLog.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        AuditLog result = auditService.createAuditEntry(payload);

        assertThat(result.getEventType()).isEqualTo("BATCH_COMPLETED");
        assertThat(result.getEntityType()).isEqualTo("ReconciliationBatch");
        assertThat(result.getAction()).isEqualTo(AuditAction.STATUS_CHANGE);
        assertThat(result.getTraceId()).isEqualTo("abc123def456");

        verify(auditLogRepository).save(any(AuditLog.class));
    }

    @Test
    @DisplayName("should use defaults for missing payload fields")
    void shouldUseDefaultsForMissingFields() {
        Map<String, Object> minimalPayload = Map.of();

        when(auditLogRepository.save(any(AuditLog.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        AuditLog result = auditService.createAuditEntry(minimalPayload);

        assertThat(result.getEventType()).isEqualTo("UNKNOWN");
        assertThat(result.getEntityType()).isEqualTo("UNKNOWN");
        assertThat(result.getAction()).isEqualTo(AuditAction.CREATE); // default
        assertThat(result.getActor()).isEqualTo("system"); // default
    }

    @Test
    @DisplayName("should capture previous and new state JSONB fields")
    void shouldCaptureJsonbState() {
        Map<String, Object> previousState = Map.of("status", "PROCESSING");
        Map<String, Object> newState = Map.of("status", "COMPLETED", "matched", 42);

        Map<String, Object> payload = Map.of(
                "eventType", "STATUS_CHANGE",
                "entityType", "Batch",
                "entityId", UUID.randomUUID().toString(),
                "action", "UPDATE",
                "actor", "worker-1",
                "previousState", previousState,
                "newState", newState
        );

        when(auditLogRepository.save(any(AuditLog.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        AuditLog result = auditService.createAuditEntry(payload);

        assertThat(result.getPreviousState()).containsEntry("status", "PROCESSING");
        assertThat(result.getNewState()).containsEntry("status", "COMPLETED");
        assertThat(result.getNewState()).containsEntry("matched", 42);
    }
}
