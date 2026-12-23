package com.finops.worker.ai;

import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/** The connection to the model. It gets more time than other services, but not endless time. */
@Configuration
@ConditionalOnProperty(name = "reconciliation.ai.enabled", havingValue = "true")
class OllamaConfig {

    @Bean
    OllamaApi ollamaApi(RestClient.Builder http, ClientHttpRequestFactoryBuilder<?> factories, HttpClientSettings settings,
                        @Value("${spring.ai.ollama.base-url}") String url, @Value("${reconciliation.ai.timeout}") Duration timeout) {
        return OllamaApi.builder().baseUrl(url)
                .restClientBuilder(http.requestFactory(factories.build(settings.withReadTimeout(timeout))))
                .build();
    }
}
