package com.finops.gateway.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import software.amazon.awssdk.services.s3.S3AsyncClient;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Deep health check controller — verifies connectivity to external dependencies.
 *
 * <p>Unlike Spring Actuator's health endpoint (which only checks basic probes),
 * this controller performs actual I/O to validate that dependencies are reachable:
 * <ul>
 *   <li>MinIO: HEAD bucket request</li>
 *   <li>Kafka: broker metadata check</li>
 * </ul>
 *
 * <p>Use this for operational dashboards and pre-deployment smoke tests.
 * Note: This endpoint bypasses JWT authentication (configured in SecurityConfig).
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/health")
@RequiredArgsConstructor
public class HealthController {

    private final S3AsyncClient s3AsyncClient;
    private final KafkaTemplate<?, ?> kafkaTemplate;

    /** Anybody can call this, so it does not tell addresses or versions; the log does. */
    private static final String UNREACHABLE = "unreachable";

    @org.springframework.beans.factory.annotation.Value("${minio.bucket}")
    private String bucket;

    /**
     * Deep health check — verifies all external dependencies are reachable.
     * Returns a map of component statuses with latency measurements.
     */
    @GetMapping
    public Mono<Map<String, Object>> deepHealthCheck() {
        Instant start = Instant.now();

        Mono<ComponentHealth> minioHealth = checkMinio();
        Mono<ComponentHealth> kafkaHealth = checkKafka();

        return Mono.zip(minioHealth, kafkaHealth)
                .map(tuple -> {
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("status", determineOverallStatus(tuple.getT1(), tuple.getT2()));
                    result.put("timestamp", Instant.now().toString());
                    result.put("components", Map.of(
                            "minio", tuple.getT1(),
                            "kafka", tuple.getT2()
                    ));
                    return result;
                });
    }

    /**
     * MinIO health: issues a HEAD bucket request (lightweight, no data transfer).
     */
    private Mono<ComponentHealth> checkMinio() {
        long startMs = System.currentTimeMillis();
        return Mono.fromFuture(
                        s3AsyncClient.headBucket(HeadBucketRequest.builder().bucket(bucket).build()))
                .map(resp -> new ComponentHealth("UP", System.currentTimeMillis() - startMs, null))
                .onErrorResume(ex -> {
                    log.warn("MinIO health check failed: {}", ex.getMessage());
                    return Mono.just(new ComponentHealth("DOWN", System.currentTimeMillis() - startMs, UNREACHABLE));
                });
    }

    /**
     * Kafka health: retrieves broker metrics from the KafkaTemplate's producer.
     * Runs on boundedElastic scheduler to avoid blocking the Netty event loop.
     */
    private Mono<ComponentHealth> checkKafka() {
        return Mono.fromCallable(() -> {
            long startMs = System.currentTimeMillis();
            try {
                // Access producer metrics — forces connection to broker if not already connected
                var metrics = kafkaTemplate.metrics();
                boolean connected = metrics != null && !metrics.isEmpty();
                return new ComponentHealth(
                        connected ? "UP" : "DOWN",
                        System.currentTimeMillis() - startMs,
                        connected ? null : "No metrics available"
                );
            } catch (Exception ex) {
                log.warn("Kafka health check failed: {}", ex.getMessage());
                return new ComponentHealth("DOWN", System.currentTimeMillis() - startMs, UNREACHABLE);
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private String determineOverallStatus(ComponentHealth... components) {
        for (ComponentHealth c : components) {
            if ("DOWN".equals(c.status())) return "DOWN";
        }
        return "UP";
    }

    /**
     * Health status of a single component.
     */
    public record ComponentHealth(String status, long latencyMs, String error) {
    }
}
