package com.finops.worker.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link JwtContextPropagator} — validates JWT preservation
 * across Temporal workflow suspension boundaries.
 *
 * <p>Critical for SOX 404: if JWT context is lost during {@code Workflow.await()},
 * activities run as anonymous → SoD checks impossible, audit trails incomplete.
 */
@ExtendWith(MockitoExtension.class)
class JwtContextPropagatorTest {

    @Mock
    private JwtDecoder jwtDecoder;

    private JwtContextPropagator propagator;

    @BeforeEach
    void setUp() {
        propagator = new JwtContextPropagator(jwtDecoder);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("T2.1: getCurrentContext() extracts JWT token from SecurityContextHolder")
    void getCurrentContextExtractsJwt() {
        // Set up a JwtAuthenticationToken in SecurityContext
        Jwt jwt = Jwt.withTokenValue("eyJhbGciOiJSUzI1NiJ9.test-token-value")
            .header("alg", "RS256")
            .claim("sub", "analyst-1")
            .issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(3600))
            .build();

        SecurityContextHolder.getContext().setAuthentication(
            new JwtAuthenticationToken(jwt));

        Object context = propagator.getCurrentContext();

        assertThat(context).isNotNull();
        assertThat(context).isInstanceOf(String.class);
        assertThat((String) context).isEqualTo("eyJhbGciOiJSUzI1NiJ9.test-token-value");
    }

    @Test
    @DisplayName("T2.2: setCurrentContext() restores JWT into SecurityContextHolder")
    void setCurrentContextRestoresJwt() {
        String tokenValue = "eyJhbGciOiJSUzI1NiJ9.restored-token";

        // Mock JwtDecoder to return a JWT for the token value
        Jwt decodedJwt = Jwt.withTokenValue(tokenValue)
            .header("alg", "RS256")
            .claim("sub", "checker-1")
            .issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(3600))
            .build();
        when(jwtDecoder.decode(tokenValue)).thenReturn(decodedJwt);

        propagator.setCurrentContext(tokenValue);

        // Verify JWT was restored
        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth).isInstanceOf(JwtAuthenticationToken.class);
        assertThat(((JwtAuthenticationToken) auth).getToken().getSubject())
            .isEqualTo("checker-1");
    }

    @Test
    @DisplayName("T2.3: setCurrentContext() with non-String → no-op (no crash)")
    void setCurrentContextNonStringNoOp() {
        propagator.setCurrentContext(12345);

        // Should not crash, SecurityContext should remain empty
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    @DisplayName("T2.3b: setCurrentContext() with null → no-op (no crash)")
    void setCurrentContextNullNoOp() {
        propagator.setCurrentContext(null);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    @DisplayName("getCurrentContext() with no authentication → returns null")
    void getCurrentContextEmptyAuth() {
        // SecurityContext is empty (no authentication)
        Object context = propagator.getCurrentContext();

        assertThat(context).isNull();
    }

    @Test
    @DisplayName("unsetCurrentContext() clears SecurityContext")
    void unsetClearsContext() {
        // Set up authentication first
        Jwt jwt = Jwt.withTokenValue("test-token")
            .header("alg", "RS256")
            .claim("sub", "test-user")
            .issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(3600))
            .build();
        SecurityContextHolder.getContext().setAuthentication(
            new JwtAuthenticationToken(jwt));

        propagator.unsetCurrentContext();

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    @DisplayName("getName() returns 'jwt-propagator'")
    void getNameReturnsCorrectValue() {
        assertThat(propagator.getName()).isEqualTo("jwt-propagator");
    }

    @Test
    @DisplayName("setCurrentContext() with invalid token → clears context (fail-safe)")
    void setCurrentContextInvalidTokenClearsContext() {
        // Mock decoder to throw on invalid token
        when(jwtDecoder.decode("invalid-token"))
            .thenThrow(new RuntimeException("Invalid JWT"));

        propagator.setCurrentContext("invalid-token");

        // Should clear context, not crash
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
