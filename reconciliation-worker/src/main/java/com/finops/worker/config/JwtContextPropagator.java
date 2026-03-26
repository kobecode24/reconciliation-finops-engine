package com.finops.worker.config;

import io.temporal.api.common.v1.Payload;
import io.temporal.common.converter.DataConverter;
import lombok.extern.slf4j.Slf4j;
import io.temporal.common.context.ContextPropagator;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Temporal ContextPropagator that preserves JWT across {@code Workflow.await()} suspension.
 *
 * <p><strong>Boss-Level Trap #3 (Fact-Checked):</strong> Without this propagator,
 * the SecurityContext is lost when a workflow suspends at {@code Workflow.await()}.
 * Activities executing after the suspension would run as anonymous — making SoD checks
 * impossible and audit trails incomplete.
 *
 * <p><strong>CRITICAL:</strong> This class MUST be explicitly registered via
 * {@code WorkflowClientOptions.setContextPropagators()}. Spring Boot does NOT
 * auto-discover ContextPropagator implementations.
 *
 * @see TemporalConfig#workflowClient
 */
@Slf4j
public class JwtContextPropagator implements ContextPropagator {

    private static final String JWT_KEY = "jwt-token";

    private final JwtDecoder jwtDecoder;

    public JwtContextPropagator(JwtDecoder jwtDecoder) {
        this.jwtDecoder = jwtDecoder;
    }

    @Override
    public String getName() {
        return "jwt-propagator";
    }

    @Override
    public Object getCurrentContext() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwtAuth) {
            return jwtAuth.getToken().getTokenValue();
        }
        return null;
    }

    @Override
    public void setCurrentContext(Object context) {
        if (context instanceof String tokenValue) {
            try {
                // Reconstruct SecurityContext on worker thread using Spring's JwtDecoder
                Jwt jwt = jwtDecoder.decode(tokenValue);
                SecurityContextHolder.getContext().setAuthentication(
                    new JwtAuthenticationToken(jwt));
                log.debug("JWT context restored on worker thread: sub={}", jwt.getSubject());
            } catch (Exception e) {
                log.warn("Failed to restore JWT context on worker thread: {}", e.getMessage());
                SecurityContextHolder.clearContext();
            }
        }
    }

    @Override
    public Map<String, Payload> serializeContext(Object context) {
        if (context instanceof String tokenValue) {
            Map<String, Payload> serialized = new HashMap<>();
            serialized.put(JWT_KEY,
                DataConverter.getDefaultInstance().toPayload(tokenValue).orElse(null));
            return serialized;
        }
        return Collections.emptyMap();
    }

    @Override
    public Object deserializeContext(Map<String, Payload> context) {
        if (context.containsKey(JWT_KEY)) {
            return DataConverter.getDefaultInstance()
                .fromPayload(context.get(JWT_KEY), String.class, String.class);
        }
        return null;
    }

    /**
     * Clears SecurityContext to prevent context leak between workflow executions.
     * This is NOT part of the ContextPropagator interface but used explicitly by callers.
     */
    public void unsetCurrentContext() {
        SecurityContextHolder.clearContext();
    }
}

