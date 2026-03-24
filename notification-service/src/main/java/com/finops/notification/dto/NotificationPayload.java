package com.finops.notification.dto;

import java.time.Instant;

/**
 * WebSocket notification payload pushed to dashboard clients.
 */
public record NotificationPayload(
        String type,
        String title,
        String message,
        String batchId,
        String status,
        String severity,
        Instant timestamp
) {
    public static NotificationPayload batchUpdate(String batchId, String status, String message) {
        String severity = switch (status) {
            case "COMPLETED" -> "success";
            case "FAILED" -> "error";
            case "PROCESSING" -> "info";
            default -> "info";
        };
        return new NotificationPayload(
                "BATCH_UPDATE", "Batch Update", message,
                batchId, status, severity, Instant.now());
    }

    public static NotificationPayload alert(String title, String message) {
        return new NotificationPayload(
                "ALERT", title, message,
                null, null, "warning", Instant.now());
    }
}
