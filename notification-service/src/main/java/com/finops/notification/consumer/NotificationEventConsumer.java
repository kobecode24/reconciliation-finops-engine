package com.finops.notification.consumer;

import com.finops.notification.dto.NotificationPayload;
import com.finops.notification.service.EmailNotificationService;
import com.finops.notification.service.WebSocketNotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Kafka consumer — listens for notification events from the Outbox Relay.
 * Dispatches notifications via WebSocket (real-time) and email (async).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationEventConsumer {

    private final WebSocketNotificationService webSocketService;
    private final EmailNotificationService emailService;

    @KafkaListener(
            topics = "finops.notification.events",
            groupId = "notification-group",
            containerFactory = "kafkaListenerContainerFactory"
    )
    public void consumeNotificationEvent(Map<String, Object> event) {
        String eventType = (String) event.getOrDefault("type", "UNKNOWN");
        String batchId = (String) event.get("batchId");
        String status = (String) event.getOrDefault("status", "UNKNOWN");

        log.info("Received notification event: type={}, batchId={}", eventType, batchId);

        try {
            // 1. Push real-time WebSocket notification
            String message = buildMessage(eventType, status, event);
            NotificationPayload payload = NotificationPayload.batchUpdate(batchId, status, message);

            if (batchId != null) {
                webSocketService.notifyBatchUpdate(batchId, payload);
            }
            webSocketService.broadcastNotification(payload);

            // 2. Send email for completion/failure events
            if ("BATCH_COMPLETED".equals(eventType) || "BATCH_FAILED".equals(eventType)) {
                String recipientEmail = (String) event.get("recipientEmail");
                if (recipientEmail != null) {
                    int matched = getInt(event, "matchedRecords");
                    int unmatched = getInt(event, "unmatchedRecords");
                    emailService.notifyBatchCompletion(recipientEmail, batchId, status, matched, unmatched);
                }
            }

        } catch (Exception e) {
            log.error("Failed to process notification event: type={}, batchId={}", eventType, batchId, e);
        }
    }

    private String buildMessage(String eventType, String status, Map<String, Object> event) {
        return switch (eventType) {
            case "BATCH_COMPLETED" -> String.format("Batch reconciliation completed. %s matched, %s unmatched.",
                    event.getOrDefault("matchedRecords", 0), event.getOrDefault("unmatchedRecords", 0));
            case "BATCH_FAILED" -> "Batch reconciliation failed. Check the dashboard for details.";
            case "MATCH_FOUND" -> "New match found in reconciliation batch.";
            case "DISCREPANCY_DETECTED" -> "Discrepancy detected — manual review required.";
            default -> "Reconciliation update: " + status;
        };
    }

    private int getInt(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (value instanceof Number) return ((Number) value).intValue();
        return 0;
    }
}
