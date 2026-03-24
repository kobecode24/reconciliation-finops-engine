package com.finops.gateway.service;

import com.finops.gateway.config.KafkaTopicConfig;
import com.finops.gateway.dto.ClaimCheckEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Publishes Claim-Check events to Kafka.
 * The event contains the MinIO object key — NOT the file content.
 * Uses the batchId as the Kafka message key for partition affinity.
 *
 * Note: KafkaTemplate is blocking (it uses the Kafka producer's internal buffer).
 * We wrap it in Mono.fromFuture() and subscribe on a bounded elastic scheduler
 * to avoid blocking the Netty event loop.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EventPublisherService {

    private final KafkaTemplate<String, ClaimCheckEvent> kafkaTemplate;

    /**
     * Publishes a ClaimCheckEvent to the batch ingestion topic.
     * Returns a Mono that completes when the Kafka acknowledgment arrives.
     *
     * @param event the claim check event containing the MinIO reference
     * @return Mono<Void> — completes on successful publish
     */
    public Mono<Void> publishBatchIngestionEvent(ClaimCheckEvent event) {
        String key = event.batchId().toString();

        return Mono.fromFuture(
                        kafkaTemplate.send(KafkaTopicConfig.BATCH_INGESTION_TOPIC, key, event)
                                .toCompletableFuture())
                .subscribeOn(Schedulers.boundedElastic()) // Kafka send can block briefly
                .doOnSuccess(result -> {
                    var metadata = result.getRecordMetadata();
                    log.info("Batch ingestion event published: batchId={}, topic={}, partition={}, offset={}",
                            event.batchId(), metadata.topic(), metadata.partition(), metadata.offset());
                })
                .doOnError(ex ->
                        log.error("Failed to publish batch ingestion event: batchId={}, error={}",
                                event.batchId(), ex.getMessage(), ex))
                .then();
    }
}
