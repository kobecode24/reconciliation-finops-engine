package com.finops.worker.config;

import jakarta.servlet.DispatcherType;
import com.finops.common.security.FinopsJwt;
import com.finops.common.tenant.TenantFilter;
import com.finops.worker.service.UserDirectory;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Who may do what. Makers (and analysts) prepare: upload, start runs, propose matches, correct.
 * Checkers decide: approve, reject, settle open items, sign off. Auditors only read.
 */
@Configuration
public class SecurityConfig {

    private static final String[] MAKERS = {"MAKER", "ANALYST", "ADMIN"};
    private static final String[] CHECKERS = {"CHECKER", "ADMIN"};

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, UserDirectory users) {
        return http
                .csrf(AbstractHttpConfigurer::disable) // no cookies, every request carries a token
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt ->
                        jwt.jwtAuthenticationConverter(FinopsJwt.authenticationConverter())))
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll() // otherwise every error becomes a 403
                        .requestMatchers("/actuator/**", "/v3/api-docs/**", "/swagger-ui/**").permitAll()
                        .requestMatchers("/api/v1/history/**").hasAnyRole("AUDITOR", "ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/**")
                                .hasAnyRole("MAKER", "ANALYST", "CHECKER", "AUDITOR", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/rules").hasRole("ADMIN")
                        .requestMatchers("/api/v1/accounts/**").hasAnyRole("MAKER", "ADMIN")
                        .requestMatchers("/api/v1/review/**", "/api/v1/runs/*/sign-off", "/api/v1/breaks/*/close")
                                .hasAnyRole(CHECKERS)
                        .requestMatchers("/api/v1/breaks/**").hasAnyRole("MAKER", "ANALYST", "CHECKER", "ADMIN")
                        .requestMatchers("/api/**").hasAnyRole(MAKERS)
                        .anyRequest().denyAll())
                .addFilterAfter(new TenantFilter(), AuthorizationFilter.class)
                .addFilterAfter(new RememberUserFilter(users), TenantFilter.class)
                .build();
    }

    @Bean
    public JwtDecoder jwtDecoder(
            @Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri}") String jwkSetUri,
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuerUri) {
        return FinopsJwt.decoder(jwkSetUri, issuerUri);
    }

    private static final class RememberUserFilter extends OncePerRequestFilter {
        private final UserDirectory users;

        private RememberUserFilter(UserDirectory users) {
            this.users = users;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token) {
                users.remember(token.getToken());
            }
            chain.doFilter(request, response);
        }
    }
}
