package com.finops.gateway.config;

import com.finops.gateway.controller.AuditProxyController;
import com.finops.gateway.controller.BatchIngestionController;
import com.finops.gateway.controller.BatchProxyController;
import com.finops.gateway.controller.HealthController;
import com.finops.gateway.service.ClaimCheckService;
import com.finops.gateway.service.EventPublisherService;
import com.finops.gateway.service.FileValidationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import software.amazon.awssdk.services.s3.S3AsyncClient;
import org.springframework.kafka.core.KafkaTemplate;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Integration test for {@link SecurityConfig} — RBAC enforcement via mockJwt().
 *
 * <p><strong>TRAP B MITIGATION:</strong> Uses {@code SecurityMockServerConfigurers.mockJwt()}
 * to inject proper {@code JwtAuthenticationToken} (NOT {@code @WithMockUser} which creates
 * {@code UsernamePasswordAuthenticationToken} — wrong token type for OAuth2 security chains).
 *
 * <p>Verifies that the SecurityConfig path matchers enforce correct access:
 * <ul>
 *   <li>Public endpoints: actuator, swagger, health, ws</li>
 *   <li>POST /api/v1/batches → requires FINOPS_ANALYST or FINOPS_ADMIN</li>
 *   <li>GET /api/v1/batches → requires FINOPS_ANALYST, FINOPS_ADMIN, or FINOPS_AUDITOR</li>
 *   <li>Unauthenticated requests → 401 Unauthorized</li>
 *   <li>Wrong role → 403 Forbidden</li>
 * </ul>
 *
 * @see SecurityConfig
 * @see KeycloakJwtRoleConverter
 */
@WebFluxTest({
        BatchIngestionController.class,
        BatchProxyController.class,
        AuditProxyController.class,
        HealthController.class
})
@Import(SecurityConfig.class)
@DisplayName("SecurityConfig — RBAC Path Matcher Enforcement")
class SecurityConfigIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    // ── Mock all service dependencies so controllers can instantiate ──
    @MockitoBean
    private FileValidationService fileValidationService;
    @MockitoBean
    private ClaimCheckService claimCheckService;
    @MockitoBean
    private EventPublisherService eventPublisherService;
    @MockitoBean
    private WebClient workerWebClient;
    @MockitoBean(name = "auditWebClient")
    private WebClient auditWebClient;
    @MockitoBean
    private S3AsyncClient s3AsyncClient;
    @MockitoBean
    private KafkaTemplate<?, ?> kafkaTemplate;

    // ═══════════════════════════════════════════════════════════════════
    // Public Endpoints — No Auth Required
    // ═══════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("Public Endpoints — No Auth Required")
    class PublicEndpoints {

        @Test
        @DisplayName("GET /api/v1/health → 200 (public, no JWT needed)")
        void healthEndpointPublic() {
            // Health controller needs mock responses to avoid NPE
            webTestClient
                    .get()
                    .uri("/api/v1/health")
                    .exchange()
                    .expectStatus().isOk().expectBody().returnResult();
            // May return 500 due to null minio/kafka — but NOT 401/403
            // The key assertion is: it's NOT rejected by security
        }

        @Test
        @DisplayName("GET /actuator/health → 200 (public)")
        void actuatorPublic() {
            webTestClient
                    .get()
                    .uri("/actuator/health")
                    .exchange()
                    // May be 404 (no actuator in test slice) but NOT 401
                    .expectStatus().value(status ->
                            assertStatusNotUnauthorized(status));
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // Unauthenticated Access — 401 Unauthorized
    // ═══════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("Unauthenticated → 401 Unauthorized")
    class UnauthenticatedAccess {

        @Test
        @DisplayName("GET /api/v1/batches without JWT → 401")
        void getBatchesUnauthenticated() {
            webTestClient
                    .get()
                    .uri("/api/v1/batches")
                    .exchange()
                    .expectStatus().isUnauthorized();
        }

        @Test
        @DisplayName("POST /api/v1/batches without JWT → 401")
        void postBatchesUnauthenticated() {
            webTestClient
                    .post()
                    .uri("/api/v1/batches")
                    .exchange()
                    .expectStatus().isUnauthorized();
        }

        @Test
        @DisplayName("GET /api/v1/audit without JWT → 401")
        void getAuditUnauthenticated() {
            webTestClient
                    .get()
                    .uri("/api/v1/audit")
                    .exchange()
                    .expectStatus().isUnauthorized();
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // RBAC — Correct Role Grants Access
    // ═══════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("RBAC — Authorized Role Grants Access")
    class AuthorizedAccess {

        @Test
        @DisplayName("ANALYST can GET /api/v1/batches")
        void analystCanGetBatches() {
            // Mock so the proxy doesn't NPE on the WebClient call
            when(workerWebClient.get()).thenReturn(WebClient.builder().build().get());

            webTestClient
                    .mutateWith(mockJwtWithRole("ROLE_FINOPS_ANALYST"))
                    .get()
                    .uri("/api/v1/batches")
                    .exchange()
                    // Expect NOT 401/403 — the security layer passes.
                    // May be 500 due to unmocked downstream, which is fine.
                    .expectStatus().value(status ->
                            assertStatusNotForbiddenOrUnauthorized(status));
        }

        @Test
        @DisplayName("AUDITOR can GET /api/v1/batches (read-only)")
        void auditorCanGetBatches() {
            when(workerWebClient.get()).thenReturn(WebClient.builder().build().get());

            webTestClient
                    .mutateWith(mockJwtWithRole("ROLE_FINOPS_AUDITOR"))
                    .get()
                    .uri("/api/v1/batches")
                    .exchange()
                    .expectStatus().value(status ->
                            assertStatusNotForbiddenOrUnauthorized(status));
        }

        @Test
        @DisplayName("ADMIN can GET /api/v1/batches")
        void adminCanGetBatches() {
            when(workerWebClient.get()).thenReturn(WebClient.builder().build().get());

            webTestClient
                    .mutateWith(mockJwtWithRole("ROLE_FINOPS_ADMIN"))
                    .get()
                    .uri("/api/v1/batches")
                    .exchange()
                    .expectStatus().value(status ->
                            assertStatusNotForbiddenOrUnauthorized(status));
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // RBAC — Wrong Role → 403 Forbidden
    // ═══════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("RBAC — Wrong Role → 403 Forbidden")
    class ForbiddenAccess {

        @Test
        @DisplayName("VIEWER (unauthorized role) cannot POST /api/v1/batches → 403")
        void viewerCannotPostBatches() {
            webTestClient
                    .mutateWith(mockJwtWithRole("ROLE_VIEWER"))
                    .post()
                    .uri("/api/v1/batches")
                    .exchange()
                    .expectStatus().isForbidden();
        }

        @Test
        @DisplayName("AUDITOR cannot POST /api/v1/batches → 403 (read-only role)")
        void auditorCannotPostBatches() {
            webTestClient
                    .mutateWith(mockJwtWithRole("ROLE_FINOPS_AUDITOR"))
                    .post()
                    .uri("/api/v1/batches")
                    .exchange()
                    .expectStatus().isForbidden();
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // Helpers
    // ═══════════════════════════════════════════════════════════════════

    private SecurityMockServerConfigurers.JwtMutator mockJwtWithRole(String role) {
        return SecurityMockServerConfigurers.mockJwt()
                .authorities(new SimpleGrantedAuthority(role))
                .jwt(jwt -> jwt
                        .subject("test-user")
                        .claim("preferred_username", "tester"));
    }

    private void assertStatusNotUnauthorized(int status) {
        if (status == 401) {
            throw new AssertionError("Expected NOT 401 Unauthorized, but got 401. " +
                    "Security chain rejected the request when it should have been public.");
        }
    }

    private void assertStatusNotForbiddenOrUnauthorized(int status) {
        if (status == 401 || status == 403) {
            throw new AssertionError("Expected NOT 401/403, but got " + status +
                    ". Security chain rejected the request when the role should have been authorized.");
        }
    }
}
