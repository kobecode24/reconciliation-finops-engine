package com.finops.worker.config;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Actuator health indicator for the local Ollama service.
 *
 * <p>Reports UP/DOWN status for monitoring dashboards (Grafana, K8s probes).
 * Only registered when AI is enabled to prevent unnecessary health check failures.
 */
@Component("ollama")
@ConditionalOnProperty(name = "reconciliation.ai.enabled", havingValue = "true")
public class OllamaHealthIndicator implements HealthIndicator {

    private final RestClient restClient;
    private final String baseUrl;

    public OllamaHealthIndicator(
            @org.springframework.beans.factory.annotation.Value("${spring.ai.ollama.base-url:http://127.0.0.1:11434}") String baseUrl) {
        this.baseUrl = baseUrl;
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .build();
    }

    @Override
    public Health health() {
        try {
            // Ollama exposes GET /api/tags to list loaded models
            String response = restClient.get()
                    .uri("/api/tags")
                    .retrieve()
                    .body(String.class);

            return Health.up()
                    .withDetail("url", baseUrl)
                    .withDetail("status", "reachable")
                    .build();

        } catch (Exception e) {
            return Health.down()
                    .withDetail("url", baseUrl)
                    .withDetail("error", e.getMessage())
                    .build();
        }
    }
}
