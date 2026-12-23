package com.finops.gateway.config;

import tools.jackson.databind.json.JsonMapper;
import com.finops.gateway.dto.ClaimCheckEvent;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.serializer.JacksonJsonSerializer;

import java.util.HashMap;
import java.util.Map;

/**
 * Kafka producer configuration for the API Gateway.
 *
 * <p>Key guarantees:
 * <ul>
 *   <li>{@code acks=all} — message committed to all in-sync replicas before ACK</li>
 *   <li>{@code enable.idempotence=true} — exactly-once delivery per session</li>
 *   <li>{@code retries=3} — transient broker failures retried with backoff</li>
 *   <li>{@code linger.ms=5} — micro-batch for throughput</li>
 *   <li>{@code setAddTypeInfo(true)} — explicitly emits {@code __TypeId__} header
 *       so the consumer's {@code TYPE_MAPPINGS} can map the event to {@code LinkedHashMap},
 *       decoupling the worker from the gateway's DTO classpath.</li>
 * </ul>
 */
@Configuration
public class KafkaProducerConfig {

    @Value("${spring.kafka.bootstrap-servers:localhost:9092}")
    private String bootstrapServers;

    /**
     * ProducerFactory using Spring's auto-configured ObjectMapper.
     *
     * <p>Uses Spring Boot's ObjectMapper (JavaTimeModule registered, ISO-8601 for Instant).
     * {@code setAddTypeInfo(true)} is called explicitly because the deprecated
     * {@code JacksonJsonSerializer(ObjectMapper)} constructor does not guarantee type header
     * emission without this explicit call in Spring Kafka 3.x.
     *
     * @param objectMapper Spring Boot's auto-configured ObjectMapper
     */
    @Bean
    public ProducerFactory<String, ClaimCheckEvent> producerFactory(JsonMapper jsonMapper) {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);

        // Durability: all in-sync replicas must acknowledge
        props.put(ProducerConfig.ACKS_CONFIG, "all");

        // Exactly-once semantics: prevents duplicate messages on transient retry
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);

        // Retry transient broker failures (network blips, leader election)
        props.put(ProducerConfig.RETRIES_CONFIG, 3);
        props.put(ProducerConfig.RETRY_BACKOFF_MS_CONFIG, 100);

        // Micro-batching: accumulate up to 5ms for better throughput
        props.put(ProducerConfig.LINGER_MS_CONFIG, 5);
        props.put(ProducerConfig.BATCH_SIZE_CONFIG, 16384);

        // Compression: LZ4 = fastest for small JSON payloads
        props.put(ProducerConfig.COMPRESSION_TYPE_CONFIG, "lz4");

        // Timeouts: fail fast on unresponsive brokers
        props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 10000);
        props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 30000);

        // ── Value Serializer ─────────────────────────────────────
        // Spring's JsonMapper: Instant → ISO-8601, UUID → String
        // setAddTypeInfo(true): explicitly emits __TypeId__ = com.finops.gateway.dto.ClaimCheckEvent
        // Consumer TYPE_MAPPINGS then maps that header to java.util.LinkedHashMap,
        // decoupling the worker from the gateway's DTO classpath.
        JacksonJsonSerializer<ClaimCheckEvent> valueSerializer = new JacksonJsonSerializer<>(jsonMapper);
        valueSerializer.setAddTypeInfo(true);

        return new DefaultKafkaProducerFactory<>(
                props,
                new StringSerializer(),
                valueSerializer);
    }

    @Bean
    public KafkaTemplate<String, ClaimCheckEvent> kafkaTemplate(
            ProducerFactory<String, ClaimCheckEvent> producerFactory) {
        KafkaTemplate<String, ClaimCheckEvent> template = new KafkaTemplate<>(producerFactory);
        template.setObservationEnabled(true); // the trace goes on in the messages
        return template;
    }
}
