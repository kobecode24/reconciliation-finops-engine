package com.finops.worker.service;

import com.finops.common.tenant.TenantContext;
import io.micrometer.tracing.Tracer;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Writes events to the outbox, in the transaction of the change they describe: either both are
 * stored or none. {@link OutboxRelay} sends them.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class EventPublisher {

    public static final String AUDIT_TOPIC = "finops.audit.events";
    public static final String NOTIFICATION_TOPIC = "finops.notification.events";

    /** Answers to the data synthesis service. */
    public static final String SYNTHESIS_FEEDBACK_TOPIC = "synthesis.feedback";

    /** Read by this service itself, see {@code RunRequestConsumer}. */
    public static final String RUN_TOPIC = "finops.run.requests";

    /** Actor of everything that no person started. */
    public static final String SYSTEM = "system";

    private final JdbcClient jdbc;
    private final JsonMapper jsonMapper;
    private final UserDirectory users;
    private final ObjectProvider<Tracer> tracer;

    /** Values of {@code AuditAction} in the audit service. */
    public enum Action {
        CREATE, UPDATE, MATCH, REJECT, MANUAL_OVERRIDE, STATUS_CHANGE, FILE_UPLOAD, FILE_DOWNLOAD
    }

    public void audit(String eventType, Action action, String entityType, UUID entityId, String actor,
                      Map<String, ?> before, Map<String, ?> after) {
        Map<String, Object> event = event(eventType, entityId);
        event.put("entityType", entityType);
        event.put("action", action);
        event.put("actor", actor);
        event.put("previousState", before);
        event.put("newState", after);
        var span = tracer.getIfAvailable() == null ? null : tracer.getObject().currentSpan();
        if (span != null) {
            event.put("traceId", span.context().traceId());
        }
        store(AUDIT_TOPIC, entityId, event);
    }

    /**
     * Informs the users of the tenant.
     *
     * @param userId gets an email as well; null for nobody
     */
    public void notify(String eventType, UUID entityId, String userId, Map<String, ?> details) {
        Map<String, Object> event = event(eventType, entityId);
        event.put("recipientEmail", userId == null ? null : users.emailOf(userId).orElse(null));
        event.put("newState", details);
        store(NOTIFICATION_TOPIC, entityId, event);
    }

    /** Tells the data synthesis service what became of one of its files. */
    public void synthesisFeedback(UUID batchId, Map<String, ?> result) {
        Map<String, Object> feedback = new HashMap<>(result);
        feedback.put("batchId", batchId);
        store(SYNTHESIS_FEEDBACK_TOPIC, batchId, feedback);
    }

    /** Starts the workflow of a run. Over the outbox, so that no run is left without one. */
    public void requestRun(UUID runId) {
        store(RUN_TOPIC, runId, Map.of("tenantId", TenantContext.require(), "id", runId));
    }

    private static Map<String, Object> event(String eventType, UUID entityId) {
        Map<String, Object> event = new HashMap<>();
        event.put("eventId", UUID.randomUUID());
        event.put("tenantId", TenantContext.require());
        event.put("eventType", eventType);
        event.put("entityId", entityId);
        event.put("occurredAt", Instant.now());
        return event;
    }

    private void store(String topic, UUID key, Map<String, Object> event) {
        jdbc.sql("INSERT INTO outbox_events (topic, message_key, payload) VALUES (:topic, :key, :payload::jsonb)")
                .param("topic", topic)
                .param("key", key)
                .param("payload", jsonMapper.writeValueAsString(event))
                .update();
    }
}
