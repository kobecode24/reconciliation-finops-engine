package com.finops.worker.ai;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Shows in /actuator/health whether the model answers. The worker is ready without it. */
@Component("ollama")
@ConditionalOnProperty(name = "reconciliation.ai.enabled", havingValue = "true")
class OllamaHealthIndicator implements HealthIndicator {

    private final RestClient http;
    private final String url;

    OllamaHealthIndicator(RestClient.Builder http, @Value("${spring.ai.ollama.base-url}") String url) {
        this.http = http.baseUrl(url).build();
        this.url = url;
    }

    @Override
    public Health health() {
        try {
            http.get().uri("/api/version").retrieve().toBodilessEntity();
            return Health.up().withDetail("url", url).build();
        } catch (RestClientException e) {
            return Health.down(e).withDetail("url", url).build();
        }
    }
}
