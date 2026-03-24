package com.finops.notification.service;

import com.finops.notification.dto.NotificationPayload;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

/**
 * Pushes real-time notifications to WebSocket-connected dashboard clients.
 *
 * Destinations:
 *   /topic/batches/{batchId}  — batch-specific status updates
 *   /topic/notifications      — global notification feed
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WebSocketNotificationService {

    private final SimpMessagingTemplate messagingTemplate;

    /**
     * Sends a batch-specific update to subscribed clients.
     */
    public void notifyBatchUpdate(String batchId, NotificationPayload payload) {
        String destination = "/topic/batches/" + batchId;
        messagingTemplate.convertAndSend(destination, payload);
        log.info("WebSocket notification sent: destination={}, type={}", destination, payload.type());
    }

    /**
     * Broadcasts a notification to the global feed.
     */
    public void broadcastNotification(NotificationPayload payload) {
        messagingTemplate.convertAndSend("/topic/notifications", payload);
        log.info("WebSocket broadcast sent: type={}, title={}", payload.type(), payload.title());
    }

    /**
     * Sends a targeted notification to a specific user.
     * Uses SimpMessagingTemplate.convertAndSendToUser() for multi-tenant isolation.
     * Client subscribes to: /user/queue/notify
     *
     * @param username the authenticated user's principal name
     * @param payload the notification payload to send
     */
    public void notifyUser(String username, NotificationPayload payload) {
        messagingTemplate.convertAndSendToUser(username, "/queue/notify", payload);
        log.info("User notification sent: user={}, type={}", username, payload.type());
    }
}
