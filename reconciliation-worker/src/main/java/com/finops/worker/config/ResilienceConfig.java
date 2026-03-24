package com.finops.worker.config;

import org.springframework.context.annotation.Configuration;

/**
 * Resilience4j configuration — uses Spring Boot auto-configuration.
 *
 * Named circuit breaker instances are defined in application.yml under:
 *   resilience4j.circuitbreaker.instances.{name}
 *
 * Usage in service classes:
 *   @CircuitBreaker(name = "minio", fallbackMethod = "fallback")
 *   @CircuitBreaker(name = "temporal", fallbackMethod = "fallback")
 *
 * Spring Boot auto-creates the CircuitBreakerRegistry bean from YAML config.
 * DO NOT manually instantiate CircuitBreakerRegistry — it conflicts with
 * the auto-configured bean and breaks @CircuitBreaker AOP annotations.
 *
 * @see <a href="https://resilience4j.readme.io/docs/getting-started-3">Resilience4j Spring Boot 3</a>
 */
@Configuration
public class ResilienceConfig {
    // All circuit breaker configuration is externalized to application.yml.
    // This class exists as documentation and to allow future Customizer beans.
    //
    // To add programmatic customization, inject Customizer<Resilience4JCircuitBreakerFactory>:
    //
    //   @Bean
    //   public Customizer<Resilience4JCircuitBreakerFactory> minioCustomizer() {
    //       return factory -> factory.configure(builder ->
    //           builder.circuitBreakerConfig(CircuitBreakerConfig.custom()
    //               .recordException(e -> e instanceof StorageException)
    //               .build()), "minio");
    //   }
}
