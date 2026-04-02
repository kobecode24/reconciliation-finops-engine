package com.finops.notification.consumer;

import com.finops.notification.dto.NotificationPayload;
import com.finops.notification.service.EmailNotificationService;
import com.finops.notification.service.WebSocketNotificationService;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.serializer.JsonSerializer;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.mock.mockito.MockBean;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Integration test for the full Kafka → Consumer → WebSocket + Email notification pipeline.
 *
 * <p><strong>Tier 4 — Full Pipeline Integration:</strong> Unlike the unit tests in
 * {@link NotificationEventConsumerTest} (which mock all dependencies), this test verifies
 * the REAL Kafka consumer wiring:
 * <ul>
 *   <li>Spring Kafka auto-configuration and listener container startup</li>
 *   <li>JsonDeserializer with trusted packages (com.finops.*)</li>
 *   <li>@KafkaListener topic binding and consumer group assignment</li>
 *   <li>Event dispatch to mocked WebSocket and Email services</li>
 * </ul>
 *
 * <p>Uses {@code @EmbeddedKafka} for an in-process Kafka broker — no Docker required.
 * WebSocket and Email services are replaced with {@code @MockitoBean} to isolate the
 * consumer wiring from infrastructure dependencies (STOMP broker, SMTP server).
 *
 * @see NotificationEventConsumer
 * @see NotificationEventConsumerTest
 */
@SpringBootTest(
        properties = {
                // Disable Redis auto-config — consumer doesn't need session cache
                "spring.data.redis.repositories.enabled=false",
                "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration,org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration",
                // Disable mail health check
                "management.health.mail.enabled=false",
                // Disable tracing to avoid OTel connection attempts
                "management.tracing.enabled=false",
        }
)
@EmbeddedKafka(
        topics = "finops.notification.events",
        partitions = 1,
        bootstrapServersProperty = "spring.kafka.bootstrap-servers"
)
@DirtiesContext  // Each test class gets a fresh application context
@DisplayName("NotificationPipelineIntegrationTest — Kafka → WebSocket + Email (EmbeddedKafka)")
class NotificationPipelineIntegrationTest {

    @Autowired
    private KafkaTemplate<String, Map<String, Object>> kafkaTemplate;

    /**
     * Replace WebSocketNotificationService with a mock — avoids needing a real STOMP broker.
     * The consumer's injection point receives this mock via Spring Boot 3.5's @MockitoBean.
     */
    @MockBean
    private WebSocketNotificationService webSocketService;

    /**
     * Replace EmailNotificationService with a mock — avoids needing SMTP/Mailhog.
     */
    @MockBean
    private EmailNotificationService emailService;

    // ═══════════════════════════════════════════════════════════════════
    // Full Pipeline Tests
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("BATCH_COMPLETED event → consumer dispatches to WebSocket + Email")
    void batchCompletedFullPipeline() {
        // Produce a BATCH_COMPLETED event to the embedded Kafka topic
        Map<String, Object> event = new HashMap<>();
        event.put("type", "BATCH_COMPLETED");
        event.put("batchId", "batch-integration-001");
        event.put("status", "COMPLETED");
        event.put("matchedRecords", 42);
        event.put("unmatchedRecords", 8);
        event.put("recipientEmail", "analyst@corp.com");

        kafkaTemplate.send("finops.notification.events", event);

        // Wait for the async consumer to process the event
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            // 1. WebSocket batch-specific notification
            verify(webSocketService).notifyBatchUpdate(
                    eq("batch-integration-001"), any(NotificationPayload.class));

            // 2. WebSocket global broadcast
            verify(webSocketService).broadcastNotification(any(NotificationPayload.class));

            // 3. Email sent for completion event
            verify(emailService).notifyBatchCompletion(
                    "analyst@corp.com", "batch-integration-001", "COMPLETED", 42, 8);
        });
    }

    @Test
    @DisplayName("MATCH_FOUND event → WebSocket only, no email triggered")
    void matchFoundNoEmail() {
        Map<String, Object> event = new HashMap<>();
        event.put("type", "MATCH_FOUND");
        event.put("batchId", "batch-integration-002");
        event.put("status", "PROCESSING");

        kafkaTemplate.send("finops.notification.events", event);

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            // WebSocket notifications sent
            verify(webSocketService).notifyBatchUpdate(
                    eq("batch-integration-002"), any(NotificationPayload.class));
            verify(webSocketService, atLeastOnce()).broadcastNotification(any(NotificationPayload.class));

            // Email NOT sent for non-completion events
            verify(emailService, never()).notifyBatchCompletion(any(), any(), any(), anyInt(), anyInt());
        });
    }

    @Test
    @DisplayName("Consumer resilience — service exception does not crash listener container")
    void consumerResilienceOnServiceError() {
        // Configure WebSocket service to throw on this specific event
        doThrow(new RuntimeException("WebSocket broker unavailable"))
                .when(webSocketService).broadcastNotification(any(NotificationPayload.class));

        Map<String, Object> event = new HashMap<>();
        event.put("type", "DISCREPANCY_DETECTED");
        event.put("batchId", "batch-integration-003");
        event.put("status", "PROCESSING");

        kafkaTemplate.send("finops.notification.events", event);

        // The consumer should catch the exception and log it (not crash)
        // Verify the consumer attempted to process (broadcastNotification was called)
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                verify(webSocketService, atLeastOnce()).broadcastNotification(any(NotificationPayload.class))
        );

        // Reset mock for subsequent tests
        reset(webSocketService);

        // Produce another event to confirm the listener container is still alive
        Map<String, Object> recoveryEvent = new HashMap<>();
        recoveryEvent.put("type", "MATCH_FOUND");
        recoveryEvent.put("batchId", "batch-integration-004");
        recoveryEvent.put("status", "PROCESSING");

        kafkaTemplate.send("finops.notification.events", recoveryEvent);

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                verify(webSocketService).notifyBatchUpdate(
                        eq("batch-integration-004"), any(NotificationPayload.class))
        );
    }

    // ═══════════════════════════════════════════════════════════════════
    // Test Configuration — KafkaTemplate for producing test events
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Provides a KafkaTemplate for producing test events.
     * The main application is consumer-only — no producer beans exist.
     * This TestConfiguration creates a producer with JSON serialization
     * matching the consumer's JsonDeserializer.
     */
    @TestConfiguration
    static class KafkaProducerTestConfig {

        @Bean
        public ProducerFactory<String, Map<String, Object>> testProducerFactory(
                EmbeddedKafkaBroker embeddedKafkaBroker) {
            Map<String, Object> props = new HashMap<>();
            props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, embeddedKafkaBroker.getBrokersAsString());
            props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
            props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, JsonSerializer.class);
            return new DefaultKafkaProducerFactory<>(props);
        }

        @Bean
        public KafkaTemplate<String, Map<String, Object>> kafkaTemplate(
                ProducerFactory<String, Map<String, Object>> producerFactory) {
            return new KafkaTemplate<>(producerFactory);
        }
    }
}
