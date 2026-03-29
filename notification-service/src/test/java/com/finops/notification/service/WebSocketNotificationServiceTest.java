package com.finops.notification.service;

import com.finops.notification.dto.NotificationPayload;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

/**
 * Unit tests for {@link WebSocketNotificationService} — STOMP real-time push.
 *
 * <p>Tests verify:
 * <ul>
 *   <li>Batch-specific notifications → /topic/batches/{batchId}</li>
 *   <li>Global broadcast → /topic/notifications</li>
 *   <li>User-targeted notifications → /user/{username}/queue/notify</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("WebSocketNotificationService — STOMP Push Notifications")
class WebSocketNotificationServiceTest {

    @Mock
    private SimpMessagingTemplate messagingTemplate;

    @InjectMocks
    private WebSocketNotificationService service;

    @Test
    @DisplayName("notifyBatchUpdate → sends to /topic/batches/{batchId}")
    void notifyBatchUpdate() {
        String batchId = "550e8400-e29b-41d4-a716-446655440000";
        NotificationPayload payload = NotificationPayload.batchUpdate(
                batchId, "COMPLETED", "Batch reconciliation completed.");

        service.notifyBatchUpdate(batchId, payload);

        verify(messagingTemplate).convertAndSend(
                eq("/topic/batches/" + batchId),
                eq(payload)
        );
    }

    @Test
    @DisplayName("broadcastNotification → sends to /topic/notifications")
    void broadcastNotification() {
        NotificationPayload payload = NotificationPayload.alert(
                "System Alert", "New batch uploaded");

        service.broadcastNotification(payload);

        verify(messagingTemplate).convertAndSend(
                eq("/topic/notifications"),
                eq(payload)
        );
    }

    @Test
    @DisplayName("notifyUser → sends to /user/{username}/queue/notify")
    void notifyUser() {
        NotificationPayload payload = NotificationPayload.batchUpdate(
                "batch-123", "PROCESSING", "Your batch is being processed.");

        service.notifyUser("analyst-jane", payload);

        verify(messagingTemplate).convertAndSendToUser(
                eq("analyst-jane"),
                eq("/queue/notify"),
                eq(payload)
        );
    }
}
