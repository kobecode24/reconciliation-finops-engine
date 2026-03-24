package com.finops.gateway.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;

/**
 * WebFlux cross-cutting configuration.
 *
 * <p>CORS is handled in {@link SecurityConfig} to ensure proper integration
 * with the security filter chain (pre-flight OPTIONS must pass before authn).
 *
 * <p>This class is reserved for future cross-cutting concerns such as:
 * <ul>
 *   <li>Custom request/response logging filters</li>
 *   <li>Rate limiting (when adding Spring Cloud Gateway)</li>
 *   <li>Request size limits beyond codec defaults</li>
 * </ul>
 */
@Slf4j
@Configuration
public class WebConfig {
    // CORS is consolidated in SecurityConfig to avoid duplicate filter processing.
    // Future: add @Bean WebFilter for rate limiting, request logging, etc.
}
