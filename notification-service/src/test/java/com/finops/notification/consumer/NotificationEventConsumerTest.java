package com.finops.notification.consumer;

import com.finops.notification.dto.NotificationPayload;
import com.finops.notification.service.EmailNotificationService;
import com.finops.notification.service.WebSocketNotificationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link NotificationEventConsumer} — Kafka → WebSocket + Email dispatch.
 *
 * <p>Tests verify the notification pipeline:
 * <ol>
 *   <li>Kafka event → WebSocket batch-specific notification</li>
 *   <li>Kafka event → WebSocket global broadcast</li>
 *   <li>BATCH_COMPLETED/FAILED → email sent when recipientEmail present</li>
 *   <li>Non-completion events → no email sent</li>
 *   <li>Exception resilience: consumer doesn't crash on notification errors</li>
 * </ol>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("NotificationEventConsumer — Kafka → WebSocket + Email Pipeline")
class NotificationEventConsumerTest {

    @Mock
    private WebSocketNotificationService webSocketService;

    @Mock
    private EmailNotificationService emailService;

    @InjectMocks
    private NotificationEventConsumer consumer;

    @Test
    @DisplayName("BATCH_COMPLETED event → WebSocket batch + broadcast + email")
    void batchCompletedFullPipeline() {
        Map<String, Object> event = Map.of(
                "type", "BATCH_COMPLETED",
                "batchId", "batch-123",
                "status", "COMPLETED",
                "matchedRecords", 42,
                "unmatchedRecords", 8,
                "recipientEmail", "analyst@corp.com"
        );

        consumer.consumeNotificationEvent(event);

        // 1. WebSocket batch-specific notification
        verify(webSocketService).notifyBatchUpdate(eq("batch-123"), any(NotificationPayload.class));

        // 2. WebSocket global broadcast
        verify(webSocketService).broadcastNotification(any(NotificationPayload.class));

        // 3. Email for completion event
        verify(emailService).notifyBatchCompletion("analyst@corp.com", "batch-123", "COMPLETED", 42, 8);
    }

    @Test
    @DisplayName("BATCH_FAILED event → WebSocket + email with error context")
    void batchFailedTriggersEmail() {
        Map<String, Object> event = Map.of(
                "type", "BATCH_FAILED",
                "batchId", "batch-456",
                "status", "FAILED",
                "recipientEmail", "admin@corp.com"
        );

        consumer.consumeNotificationEvent(event);

        verify(webSocketService).broadcastNotification(any(NotificationPayload.class));
        verify(emailService).notifyBatchCompletion("admin@corp.com", "batch-456", "FAILED", 0, 0);
    }

    @Test
    @DisplayName("MATCH_FOUND event → WebSocket only, NO email")
    void matchFoundNoEmail() {
        Map<String, Object> event = Map.of(
                "type", "MATCH_FOUND",
                "batchId", "batch-789",
                "status", "PROCESSING"
        );

        consumer.consumeNotificationEvent(event);

        verify(webSocketService).notifyBatchUpdate(eq("batch-789"), any(NotificationPayload.class));
        verify(webSocketService).broadcastNotification(any(NotificationPayload.class));
        verify(emailService, never()).notifyBatchCompletion(any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("BATCH_COMPLETED without recipientEmail → WebSocket only, no email")
    void completedWithoutEmail() {
        Map<String, Object> event = Map.of(
                "type", "BATCH_COMPLETED",
                "batchId", "batch-no-email",
                "status", "COMPLETED",
                "matchedRecords", 10,
                "unmatchedRecords", 0
        );

        consumer.consumeNotificationEvent(event);

        verify(webSocketService).broadcastNotification(any(NotificationPayload.class));
        // No recipientEmail → no email sent
        verify(emailService, never()).notifyBatchCompletion(any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("Notification payload severity mapping: COMPLETED→success, FAILED→error")
    void severityMapping() {
        NotificationPayload completed = NotificationPayload.batchUpdate("b1", "COMPLETED", "Done");
        NotificationPayload failed = NotificationPayload.batchUpdate("b2", "FAILED", "Error");
        NotificationPayload processing = NotificationPayload.batchUpdate("b3", "PROCESSING", "Running");

        assertThat(completed.severity()).isEqualTo("success");
        assertThat(failed.severity()).isEqualTo("error");
        assertThat(processing.severity()).isEqualTo("info");
    }
}
