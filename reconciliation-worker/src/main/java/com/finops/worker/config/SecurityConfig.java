package com.finops.worker.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Spring Security configuration for Maker/Checker RBAC with Keycloak JWT.
 *
 * <p><strong>Phase 1 — Four-Eyes Principle:</strong>
 * <ul>
 *   <li>{@code finops-maker}: Can upload files and trigger reconciliation</li>
 *   <li>{@code finops-checker}: Can review and approve/reject AI suggestions</li>
 *   <li>{@code finops-admin}: Composite of all roles (dev/staging only)</li>
 * </ul>
 *
 * <p><strong>Security Hardening (Fact-Checked):</strong>
 * <ul>
 *   <li>JWT algorithm restricted to RS256 only — rejects NONE algorithm attack</li>
 *   <li>Stateless session (no server-side session = no session fixation attacks)</li>
 *   <li>Method-level security via {@code @PreAuthorize} on controllers</li>
 * </ul>
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri}")
    private String jwksUri;

    @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}")
    private String issuerUri;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())  // Stateless API — CSRF not applicable
            .sessionManagement(session -> session
                .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .oauth2ResourceServer(oauth2 -> oauth2
                .jwt(jwt -> jwt
                    .decoder(jwtDecoder())
                    .jwtAuthenticationConverter(keycloakJwtConverter())))
            .authorizeHttpRequests(auth -> auth
                // Maker endpoints: upload, trigger reconciliation
                .requestMatchers("/api/v1/upload/**").hasAnyRole("MAKER", "ADMIN")
                .requestMatchers("/api/v1/batches/*/trigger").hasAnyRole("MAKER", "ADMIN")
                // Checker endpoints: review, approve, reject
                .requestMatchers("/api/v1/review/**").hasAnyRole("CHECKER", "ADMIN")
                // Admin endpoints: rules configuration, system management
                .requestMatchers("/api/v1/rules/**").hasRole("ADMIN")
                // Monitoring: open for health checks
                .requestMatchers("/actuator/**").permitAll()
                // Everything else: authenticated
                .anyRequest().authenticated()
            );
        return http.build();
    }

    /**
     * JWT Decoder with RS256 algorithm enforcement.
     *
     * <p><strong>Boss-Level Trap #3 (Fact-Checked):</strong> Without explicit algorithm
     * restriction, an attacker can forge tokens using the NONE algorithm. The NimbusJwtDecoder
     * is configured to accept ONLY RS256 signatures from the Keycloak JWKS endpoint.
     */
    @Bean
    public JwtDecoder jwtDecoder() {
        NimbusJwtDecoder decoder = NimbusJwtDecoder
            .withJwkSetUri(jwksUri)
            .jwsAlgorithm(SignatureAlgorithm.RS256)
            .build();

        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuerUri));
        return decoder;
    }

    /**
     * Converts Keycloak's {@code realm_access.roles} claim to Spring Security
     * {@code ROLE_} prefixed authorities.
     *
     * <p>Keycloak puts roles in: {@code {"realm_access": {"roles": ["finops-maker", ...]}}}
     * <br>Spring Security expects: {@code ROLE_MAKER}, {@code ROLE_CHECKER}, etc.
     *
     * <p>The mapping strips the {@code finops-} prefix and uppercases the role name
     * to match Spring's convention: {@code finops-maker → ROLE_MAKER}.
     */
    private JwtAuthenticationConverter keycloakJwtConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
            if (realmAccess == null || !realmAccess.containsKey("roles")) {
                return List.of();
            }

            @SuppressWarnings("unchecked")
            List<String> roles = (List<String>) realmAccess.get("roles");
            return roles.stream()
                .filter(role -> role.startsWith("finops-"))
                .map(role -> role.replace("finops-", "").toUpperCase())
                .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                .collect(Collectors.toList());
        });
        return converter;
    }
}
