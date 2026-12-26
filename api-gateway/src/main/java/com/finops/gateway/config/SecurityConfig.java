package com.finops.gateway.config;

import reactor.core.publisher.Mono;
import com.finops.common.security.VerifiedTokens;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableReactiveMethodSecurity;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverterAdapter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.header.CrossOriginResourcePolicyServerHttpHeadersWriter.CrossOriginResourcePolicy;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * OAuth2 Resource Server — validates JWTs issued by Keycloak.
 * Stateless session (no cookies), CORS enabled for React dashboard.
 *
 * <p>Uses {@link KeycloakJwtRoleConverter} to extract Keycloak's
 * {@code realm_access.roles} and map them to Spring Security authorities.
 * This enables {@code @PreAuthorize("hasRole('FINOPS_ADMIN')")} annotations.
 */
@Slf4j
@Configuration
@EnableWebFluxSecurity
@EnableReactiveMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final KeycloakJwtRoleConverter keycloakJwtRoleConverter;
    private final ReactiveStringRedisTemplate redis;

    @Value("${app.cors.allowed-origins}")
    private String[] allowedOrigins;

    @Value("${app.rate-limit.requests-per-minute}")
    private long requestsPerMinute;

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
        http
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .csrf(ServerHttpSecurity.CsrfSpec::disable)
            // No other site may embed an answer. The dashboard may read it, because of the CORS settings above
            .headers(headers -> headers.crossOriginResourcePolicy(policy -> policy.policy(CrossOriginResourcePolicy.SAME_ORIGIN)))
            .authorizeExchange(exchanges -> exchanges
                // Public endpoints
                .pathMatchers("/actuator/**").permitAll()
                .pathMatchers("/swagger-ui.html", "/swagger-ui/**", "/webjars/**", "/v3/api-docs/**").permitAll()
                .pathMatchers("/api/v1/health/**").permitAll()
                // Allow SockJS HTTP handshake routing to Notification Service
                .pathMatchers("/ws/**").permitAll()
                // Batch upload: analyst, maker or admin
                .pathMatchers(HttpMethod.POST, "/api/v1/batches/**").hasAnyRole("FINOPS_ANALYST", "FINOPS_MAKER", "FINOPS_ADMIN")
                // Batch and transaction queries: every finops role
                .pathMatchers(HttpMethod.GET, "/api/v1/batches/**", "/api/v1/transactions/**").hasAnyRole(
                        "FINOPS_ANALYST", "FINOPS_MAKER", "FINOPS_CHECKER", "FINOPS_ADMIN", "FINOPS_AUDITOR")
                // /api/v1/review/** and /api/v1/history/** need a login here; the worker enforces the role
                .pathMatchers("/api/v1/audit/**").hasAnyRole("FINOPS_ADMIN", "FINOPS_AUDITOR")
                .anyExchange().authenticated()
            )
            .addFilterAfter(new RateLimitFilter(redis, requestsPerMinute), SecurityWebFiltersOrder.AUTHORIZATION)
            .oauth2ResourceServer(oauth2 ->
                oauth2.jwt(jwt -> {
                    JwtAuthenticationConverter jwtConverter = new JwtAuthenticationConverter();
                    jwtConverter.setJwtGrantedAuthoritiesConverter(keycloakJwtRoleConverter);
                    jwt.jwtAuthenticationConverter(new ReactiveJwtAuthenticationConverterAdapter(jwtConverter));
                }));

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(List.of(allowedOrigins));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of(
                "Authorization", "Content-Type", "X-Requested-With",
                "x-amz-content-sha256"
        ));
        config.setExposedHeaders(List.of("Content-Disposition"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    /**
     * Custom JWT decoder — type-safe builder, no unsafe casting.
     *
     * <p>Layers the {@link SubjectClaimValidator} on top of Spring Security's
     * default validation (issuer, expiration, not-before). Any token missing the
     * {@code sub} claim is rejected with {@code 401 Unauthorized} before reaching
     * any controller method.
     *
     * <p>Uses {@link NimbusReactiveJwtDecoder#withJwkSetUri(String)} directly
     * instead of casting from {@code ReactiveJwtDecoders.fromIssuerLocation()},
     * avoiding a potential {@code ClassCastException} if Spring Security changes
     * the internal return type.
     */
    @Bean
    public ReactiveJwtDecoder jwtDecoder(
            @Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri}") String jwkSetUri,
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuerUri) {

        // 1. Build decoder from JWK Set URI — type-safe, no casting needed
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder
                .withJwkSetUri(jwkSetUri)
                .build();

        // 2. Compose default validators (exp, nbf, iss) with custom sub validator
        OAuth2TokenValidator<Jwt> compositeValidator = new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuerUri),
                new SubjectClaimValidator());

        // 3. Apply composite validator
        decoder.setJwtValidator(compositeValidator);

        VerifiedTokens verified = new VerifiedTokens();
        return token -> verified.find(token).map(Mono::just)
                .orElseGet(() -> decoder.decode(token).map(verified::add));
    }

    /**
     * Pre-warms the JWKS key cache on application startup.
     *
     * <p>In a load test the first JWKS fetch competed with user requests for
     * the same Reactor Netty connection pool → {@code PoolAcquireTimeoutException}
     * at 45s → complete authentication lockout for all subsequent requests.
     *
     * <p>Uses the same {@code @EventListener(ApplicationReadyEvent)} pattern as
     * {@link S3Config#initBucket} — proven to work with the application lifecycle.
     *
     * <p>The warmup decode will fail (invalid token format) but the underlying
     * {@code NimbusReactiveJwtDecoder} will have fetched and cached the JWK Set
     * from Keycloak's JWKS endpoint. Subsequent real decodes hit the cache.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void warmJwksCache(ApplicationReadyEvent event) {
        ReactiveJwtDecoder decoder = event.getApplicationContext().getBean(ReactiveJwtDecoder.class);
        log.info("Pre-warming JWKS key cache from Keycloak...");
        // Force a decode attempt — fails on validation but populates the JWK key cache
        decoder.decode("eyJhbGciOiJSUzI1NiJ9.e30.warmup")
                .doOnSuccess(jwt -> log.info("JWKS cache warmed successfully"))
                .doOnError(e -> log.info("JWKS cache warmed (expected decode failure: {})", e.getClass().getSimpleName()))
                .onErrorComplete()
                .subscribe();
    }
}
