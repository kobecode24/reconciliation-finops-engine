package com.finops.notification.event;

import java.util.Map;
import java.util.UUID;

/**
 * What the worker reports. Consumed once per channel (see the listeners in the channel package).
 *
 * @param recipientEmail person to inform by email, null if nobody
 * @param newState       details of the event, for example the counts of a finished run
 */
public record NotificationEvent(
        UUID eventId,
        String tenantId,
        String eventType,
        UUID entityId,
        String recipientEmail,
        Map<String, Object> newState
) {
    public NotificationEvent {
        if (eventId == null || tenantId == null || eventType == null || entityId == null) {
            throw new IllegalArgumentException("Incomplete notification event");
        }
        newState = newState == null ? Map.of() : newState;
    }
}
