package com.finops.worker.config;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.kafka.support.serializer.JacksonJsonDeserializer;
import org.springframework.util.backoff.FixedBackOff;

import java.util.HashMap;
import java.util.Map;

/**
 * Kafka consumer tuning for the Reconciliation Worker.
 *
 * <p>Key settings:
 * <ul>
 *   <li>{@code auto.offset.reset=earliest} — process all unread events after restart</li>
 *   <li>{@code enable.auto.commit=false} — manual offset commit after processing</li>
 *   <li>{@code max.poll.records=50} — bounded batch size for memory control</li>
 *   <li>{@code concurrency=3} — parallel partition consumers</li>
 *   <li>{@code AckMode.RECORD} — commit offset per record for at-least-once</li>
 * </ul>
 *
 * <p>Poison pill protection:
 * <ul>
 *   <li>{@link ErrorHandlingDeserializer} wraps {@link JacksonJsonDeserializer} — intercepts
 *       deserialization failures <em>before</em> they reach the listener, preventing
 *       infinite retry loops on malformed or schema-mismatched payloads.</li>
 *   <li>{@code USE_TYPE_INFO_HEADERS=false} — the {@code __TypeId__} header
 *       (set by the gateway producer as {@code com.finops.gateway.dto.ClaimCheckEvent})
 *       is <strong>ignored entirely</strong>. Without this, Jackson tries
 *       {@code Class.forName("com.finops.gateway.dto.ClaimCheckEvent")} on the
 *       worker classpath → {@code ClassNotFoundException} → instant DLT routing
 *       before the listener is ever called.</li>
 *   <li>{@code VALUE_DEFAULT_TYPE=LinkedHashMap} — always deserializes the payload
 *       as a generic {@code Map<String,Object>}, decoupling the worker from
 *       the gateway's DTO classpath.</li>
 *   <li>{@link DeadLetterPublishingRecoverer} with custom destination resolver — routes
 *       unprocessable records to {@code <topic>-dlt} (hyphen suffix) to match the
 *       existing {@code DeadLetterHandler} listener configuration.</li>
 * </ul>
 */
@Configuration
public class KafkaConsumerConfig {

    @Value("${spring.kafka.bootstrap-servers:localhost:9092}")
    private String bootstrapServers;

    @Value("${spring.kafka.consumer.group-id:finops-reconciliation}")
    private String groupId;

    @Bean
    public ConsumerFactory<String, Object> consumerFactory() {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);

        // ── Poison Pill Protection ────────────────────────────────
        // ErrorHandlingDeserializer wraps JacksonJsonDeserializer as a proxy.
        // On deserialization failure: suppresses the exception, returns null payload,
        // and embeds the DeserializationException in the record headers.
        // The container detects the header, bypasses @KafkaListener, and routes
        // the record directly to the DefaultErrorHandler → DLT recoverer.
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ErrorHandlingDeserializer.class);
        props.put(ErrorHandlingDeserializer.VALUE_DESERIALIZER_CLASS, JacksonJsonDeserializer.class.getName());

        // ── Type Safety (Classpath Decoupling) ───────────────────
        // ROOT CAUSE FIX: The gateway producer sends __TypeId__=com.finops.gateway.dto.ClaimCheckEvent.
        // Without USE_TYPE_INFO_HEADERS=false, JacksonJsonDeserializer tries Class.forName() on that
        // FQCN at deserialization time. Since ClaimCheckEvent is NOT on the worker classpath,
        // this throws ClassNotFoundException inside ErrorHandlingDeserializer → instant DLT
        // routing (non-retryable) before @KafkaListener is ever invoked.
        //
        // Setting USE_TYPE_INFO_HEADERS=false makes the deserializer ignore __TypeId__ entirely.
        // VALUE_DEFAULT_TYPE=LinkedHashMap is then ALWAYS used as the deserialization target.
        // This is the canonical pattern for cross-service Kafka consumers in enterprise EDA.
        props.put(JacksonJsonDeserializer.USE_TYPE_INFO_HEADERS, false);
        props.put(JacksonJsonDeserializer.VALUE_DEFAULT_TYPE, "java.util.LinkedHashMap");

        // Start from earliest unprocessed offset after restart
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");

        // Manual offset commit: only commit after successful processing
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);

        // Bounded poll: prevents OOM from large backlogs
        props.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 50);

        // Session timeout: detect dead consumers within 30s
        props.put(ConsumerConfig.SESSION_TIMEOUT_MS_CONFIG, 30000);
        props.put(ConsumerConfig.HEARTBEAT_INTERVAL_MS_CONFIG, 10000);

        // Max poll interval: allow up to 5 min for heavy reconciliation processing
        props.put(ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG, 300000);

        // ── Remediation: Cooperative Incremental Rebalancing ──────────────
        // Default RangeAssignor revokes ALL partitions on every rebalance (stop-the-world).
        // CooperativeStickyAssignor only migrates the affected partitions — other
        // consumers continue processing uninterrupted.
        // Forensic evidence: 57 consumer group generations in 10 minutes with RangeAssignor.
        props.put(ConsumerConfig.PARTITION_ASSIGNMENT_STRATEGY_CONFIG,
                "org.apache.kafka.clients.consumer.CooperativeStickyAssignor");

        // ── Remediation: Static Group Membership ──────────────────────────
        // Prevents rebalance when a consumer briefly disconnects (GC pause, restart).
        // The broker holds the member's partition assignments for session.timeout.ms
        // before triggering rebalance. HOSTNAME = Docker container ID (stable per compose).
        String instanceId = System.getenv("HOSTNAME");
        if (instanceId != null) {
            props.put(ConsumerConfig.GROUP_INSTANCE_ID_CONFIG,
                    "reconciliation-worker-" + instanceId);
        }

        return new DefaultKafkaConsumerFactory<>(props);
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, Object> kafkaListenerContainerFactory(
            KafkaTemplate<String, Object> kafkaTemplate) {

        ConcurrentKafkaListenerContainerFactory<String, Object> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(consumerFactory());

        // 3 concurrent consumers (one per partition for 3-partition topics)
        factory.setConcurrency(3);

        // Manual per-record offset commit: at-least-once delivery guarantee
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);

        // ── Dead Letter Routing ───────────────────────────────────
        // Custom destination resolver: appends "-dlt" (hyphen) instead of Spring Kafka 3.x
        // default ".DLT" (dot), matching DeadLetterHandler's @KafkaListener topic.
        // Also routes to the same partition as the original record for ordering.
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, ex) -> new TopicPartition(
                        record.topic() + "-dlt",
                        record.partition()));

        // Error handler: retry 3 times with 1s backoff, then route to DLT
        factory.setCommonErrorHandler(new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 3)));

        return factory;
    }
}
