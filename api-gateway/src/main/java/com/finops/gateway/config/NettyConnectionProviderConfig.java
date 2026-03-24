package com.finops.gateway.config;

import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

import java.time.Duration;

/**
 * Custom Reactor Netty connection pool for the API Gateway.
 *
 * <p>Replaces the default unconfigured ConnectionProvider that caused
 * 45-second {@code PoolAcquireTimeoutException} cascades during load testing.
 *
 * <p>Tuned for Ryzen 7 4800H (8c/16t) local development:
 * <ul>
 *   <li>{@code maxConnections=200}: Sufficient for local load testing with 20 VUs</li>
 *   <li>{@code pendingAcquireTimeout=10s}: Fail-fast instead of 45s default silent hang</li>
 *   <li>{@code lifo()}: Reuses warm, recently-returned connections — better cache locality</li>
 *   <li>{@code evictInBackground(30s)}: Proactive dead socket pruning before they cause errors</li>
 *   <li>{@code metrics(true)}: Exposes pool metrics to Micrometer → Prometheus → Grafana</li>
 * </ul>
 *
 * <p><strong>Forensic reference:</strong> Logs showed {@code PoolAcquireTimeoutException}
 * at 45s blocking JWT/JWKS validation → complete authentication lockout under load.
 * LIFO leasing + 10s fail-fast + background eviction prevents this cascade.
 *
 * <p>Uses Spring Cloud Gateway's {@link HttpClientCustomizer} interface (official API)
 * to apply the custom pool to the gateway's outbound HTTP client.
 *
 * @see <a href="https://docs.spring.io/spring-cloud-gateway/reference/spring-cloud-gateway-server-webflux/http-client.html">
 *      Spring Cloud Gateway - HttpClientCustomizer</a>
 * @see <a href="https://docs.spring.io/projectreactor/reactor-netty/docs/current/reference/html/http-client.html">
 *      Reactor Netty - Connection Pool</a>
 */
@Configuration
public class NettyConnectionProviderConfig {

    /**
     * Custom ConnectionProvider bean — shared by both the Spring Cloud Gateway
     * HttpClient (via {@link #gatewayHttpClientCustomizer()}) and downstream
     * WebClients (via {@link DownstreamWebClientConfig}).
     */
    @Bean
    public ConnectionProvider gatewayConnectionProvider() {
        return ConnectionProvider.builder("finops-gateway-pool")
                .maxConnections(200)                              // Ryzen 7: 200 for local dev
                .pendingAcquireTimeout(Duration.ofSeconds(10))    // Fail-fast (was: 45s default)
                .pendingAcquireMaxCount(500)                      // Queue up to 500 waiting requests
                .maxIdleTime(Duration.ofSeconds(20))              // Prune idle connections after 20s
                .maxLifeTime(Duration.ofSeconds(300))             // Recycle every 5min (< firewall timeouts)
                .lifo()                                           // LIFO: prefer warm connections
                .evictInBackground(Duration.ofSeconds(30))        // Proactive dead socket cleanup
                .metrics(true)                                    // Expose to Micrometer → Prometheus
                .build();
    }

    /**
     * Applies the custom ConnectionProvider to Spring Cloud Gateway's outbound HttpClient.
     *
     * <p>This is the official Spring Cloud Gateway mechanism for customizing the
     * Reactor Netty HTTP client. Without this, the gateway routes use the global
     * default ConnectionProvider (max 500 connections, 45s pendingAcquireTimeout,
     * FIFO leasing, no background eviction).
     */
    @Bean
    public HttpClientCustomizer gatewayHttpClientCustomizer(ConnectionProvider provider) {
        return httpClient -> HttpClient.create(provider);
    }
}
