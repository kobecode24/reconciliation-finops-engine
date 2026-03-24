package com.finops.worker.consumer;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Dead Letter Topic handler — processes messages that have exhausted all retries.
 *
 * When a Kafka message fails N times (configured via @RetryableTopic on the main consumer),
 * it lands here for:
 *   1. Enrichment — add failure reason, original topic, timestamp
 *   2. Logging — alertable log entry for monitoring
 *   3. Storage — persist to a dead letter table for manual review
 *   4. Metrics — emit Micrometer counter for Prometheus/Grafana alerting
 *
 * DLT messages are NOT retried further — they require manual intervention.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeadLetterHandler {

    private final JdbcTemplate jdbcTemplate;
    private final MeterRegistry meterRegistry;
    private final ObjectMapper objectMapper;

    @DltHandler
    @KafkaListener(topics = "finops.batch.ingestion-dlt", groupId = "dlt-group")
    public void handleDeadLetter(
            Map<String, Object> event,
            @Header(KafkaHeaders.RECEIVED_TOPIC) String topic,
            @Header(KafkaHeaders.EXCEPTION_MESSAGE) String errorMessage,
            @Header(value = KafkaHeaders.ORIGINAL_TOPIC, required = false) String originalTopic) {

        String batchId = event.containsKey("batchId") ? event.get("batchId").toString() : "UNKNOWN";

        log.error("""
                ════════════════════════════════════════════
                DEAD LETTER RECEIVED
                ════════════════════════════════════════════
                Batch ID:       {}
                Original Topic: {}
                DLT Topic:      {}
                Error:          {}
                Payload Keys:   {}
                ════════════════════════════════════════════
                """,
                batchId,
                originalTopic != null ? originalTopic : "unknown",
                topic,
                errorMessage,
                event.keySet());

        // ── Change 36: Persist to dead_letter_events table ───────────────
        try {
            String payloadJson = objectMapper.writeValueAsString(event);
            jdbcTemplate.update(
                    "INSERT INTO dead_letter_events (batch_id, original_topic, dlt_topic, error_message, payload) " +
                    "VALUES (?, ?, ?, ?, ?::jsonb)",
                    batchId,
                    originalTopic != null ? originalTopic : "unknown",
                    topic,
                    errorMessage,
                    payloadJson
            );
        } catch (Exception e) {
            log.error("Failed to persist dead letter event for batchId={}: {}", batchId, e.getMessage());
        }

        // ── Change 36: Emit Micrometer counter for Prometheus/Grafana ────
        meterRegistry.counter("finops.dlq.received.total",
                "topic", originalTopic != null ? originalTopic : "unknown"
        ).increment();
    }
}
