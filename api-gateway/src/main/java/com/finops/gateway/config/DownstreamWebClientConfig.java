package com.finops.gateway.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

/**
 * Configures {@link WebClient} beans for communicating with downstream services.
 *
 * <p>All clients share a common JWT {@link ExchangeFilterFunction} that bridges
 * the incoming request's Bearer token from the reactive security context into
 * the outgoing {@code Authorization} header. This prevents 401 errors on
 * downstream services that require authentication.</p>
 *
 * <p><strong>Remediation:</strong> Injects the custom {@link ConnectionProvider}
 * from {@link NettyConnectionProviderConfig} to ensure downstream calls use
 * the same tuned pool (10s timeout, LIFO, background eviction) as the gateway
 * routes. Without this, WebClients use a separate default pool with 45s timeout.</p>
 */
@Configuration
public class DownstreamWebClientConfig {

    private final ConnectionProvider connectionProvider;

    public DownstreamWebClientConfig(ConnectionProvider connectionProvider) {
        this.connectionProvider = connectionProvider;
    }

    /**
     * WebClient targeting the Reconciliation Worker (port 8081).
     */
    @Bean
    public WebClient workerWebClient(@Value("${services.worker.base-url}") String baseUrl) {
        return buildJwtWebClient(baseUrl);
    }

    /**
     * WebClient targeting the Audit Service (port 8083).
     */
    @Bean
    public WebClient auditWebClient(@Value("${services.audit.base-url}") String baseUrl) {
        return buildJwtWebClient(baseUrl);
    }

    /**
     * Builds a WebClient with JWT forwarding and custom connection pool.
     *
     * <p>Uses the shared {@link ConnectionProvider} bean to ensure all outbound
     * connections (gateway routes + downstream WebClients) are managed by the
     * same pool with unified metrics, timeouts, and eviction policy.</p>
     */
    private WebClient buildJwtWebClient(String baseUrl) {
        return WebClient.builder()
                .baseUrl(baseUrl)
                .clientConnector(new ReactorClientHttpConnector(
                        HttpClient.create(connectionProvider)
                ))
                .filter(jwtRelayFilter())
                .build();
    }


    /**
     * ExchangeFilterFunction that extracts the JWT from the reactive security
     * context and injects it into the outgoing request's Authorization header.
     *
     * <p>The gateway is an OAuth2 Resource Server (not Client), so the
     * authentication holds a {@link JwtAuthenticationToken} whose token value
     * is the raw Bearer string.
     */
    private ExchangeFilterFunction jwtRelayFilter() {
        return (request, next) ->
            ReactiveSecurityContextHolder.getContext()
                .map(ctx -> ctx.getAuthentication())
                .filter(auth -> auth instanceof JwtAuthenticationToken)
                .map(auth -> {
                    String tokenValue = ((JwtAuthenticationToken) auth)
                            .getToken().getTokenValue();
                    return ClientRequest.from(request)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenValue)
                            .build();
                })
                .defaultIfEmpty(request) // No auth context → forward as-is
                .flatMap(next::exchange);
    }
}
