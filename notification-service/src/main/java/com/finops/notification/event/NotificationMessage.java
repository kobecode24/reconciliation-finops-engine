package com.finops.notification.event;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.Instant;
import java.util.UUID;

/**
 * The text shown to people, the same on every channel. This is also what the dashboard receives.
 *
 * @param path page of the dashboard that shows the subject
 */
public record NotificationMessage(
        UUID id,
        String type,
        String title,
        String message,
        Severity severity,
        String path,
        Instant timestamp
) {
    public enum Severity {
        success("✅"), warning("⚠️"), error("❌");

        private final String icon;

        Severity(String icon) {
            this.icon = icon;
        }

        @JsonIgnore
        public String icon() {
            return icon;
        }
    }

    public static NotificationMessage of(NotificationEvent event) {
        String runPath = "/runs/" + event.entityId();
        return switch (event.eventType()) {
            case "RUN_COMPLETED" -> create(event, "Reconciliation completed", Severity.success, runPath,
                    "%s: %s matched, %s discrepancies, %s open".formatted(value(event, "name"),
                            value(event, "matched"), value(event, "discrepancies"), value(event, "open")));
            case "RUN_AWAITING_REVIEW" -> create(event, "Review needed", Severity.warning, "/review",
                    "%s: %s proposals wait for a decision".formatted(value(event, "name"), value(event, "proposals")));
            case "RUN_FAILED" -> create(event, "Reconciliation failed", Severity.error, runPath,
                    "%s: %s".formatted(value(event, "name"), value(event, "error")));
            case "BATCH_FAILED" -> create(event, "File could not be imported", Severity.error,
                    "/batch/" + event.entityId(),
                    "%s: %s".formatted(value(event, "fileName"), value(event, "error")));
            case "BATCH_NEEDS_REVIEW" -> create(event, "Statement needs a check", Severity.warning, "/batch/" + event.entityId(),
                    "%s was read from a PDF. Please check the marked rows.".formatted(value(event, "fileName")));
            case "BATCH_IMPORTED" -> create(event, "File imported", Severity.success, "/batch/" + event.entityId(),
                    "%s: %s records".formatted(value(event, "fileName"), value(event, "totalRecords")));
            case "BREAKS_OVERDUE" -> create(event, "Open items are overdue", Severity.warning, "/breaks",
                    "%s open items are past their due date".formatted(value(event, "count")));
            default -> throw new IllegalArgumentException("Unknown notification type: " + event.eventType());
        };
    }

    private static NotificationMessage create(NotificationEvent event, String title, Severity severity,
                                              String path, String message) {
        return new NotificationMessage(event.eventId(), event.eventType(), title, message, severity, path, Instant.now());
    }

    private static Object value(NotificationEvent event, String key) {
        return event.newState().getOrDefault(key, "?");
    }
}
