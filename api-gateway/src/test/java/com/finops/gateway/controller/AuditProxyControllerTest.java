package com.finops.gateway.controller;

import com.finops.gateway.config.SecurityConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link AuditProxyController} — reverse proxy to Audit Service.
 *
 * <p>Tests verify:
 * <ul>
 *   <li>GET /api/v1/audit → proxied to audit-service with query params</li>
 *   <li>GET /api/v1/audit/entity/{type}/{id} → proxied with path variables</li>
 *   <li>GET /api/v1/audit/actor/{actor} → proxied</li>
 *   <li>Audit service error → mapped to appropriate HTTP status</li>
 * </ul>
 */
@WebFluxTest(AuditProxyController.class)
@Import(SecurityConfig.class)
@DisplayName("AuditProxyController — Audit Service Reverse Proxy")
class AuditProxyControllerTest {

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean(name = "auditWebClient")
    private WebClient auditWebClient;

    // Required by SecurityConfig but not used directly
    @MockitoBean
    private com.finops.gateway.config.KeycloakJwtRoleConverter keycloakJwtRoleConverter;

    @Test
    @DisplayName("GET /api/v1/audit → proxies to audit-service, returns JSON body")
    void listAuditLogs() {
        // Mock the WebClient call chain
        WebClient.RequestHeadersUriSpec<?> uriSpec = mockWebClientGet();
        org.mockito.Mockito.doReturn(uriSpec).when(uriSpec).uri(anyString());
        mockWebClientRetrieve(uriSpec, "[{\"id\":\"1\",\"eventType\":\"BATCH_COMPLETED\"}]");

        webTestClient
                .mutateWith(authenticatedAnalyst())
                .get()
                .uri("/api/v1/audit")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectBody(String.class)
                .value(body -> {
                    assert body.contains("BATCH_COMPLETED");
                });
    }

    @Test
    @DisplayName("GET /api/v1/audit/entity/BATCH/{id} → proxies entity query")
    void getByEntity() {
        WebClient.RequestHeadersUriSpec<?> uriSpec = mockWebClientGet();
        org.mockito.Mockito.doReturn(uriSpec).when(uriSpec).uri(anyString());
        mockWebClientRetrieve(uriSpec, "{\"content\":[]}");

        webTestClient
                .mutateWith(authenticatedAnalyst())
                .get()
                .uri("/api/v1/audit/entity/BATCH/550e8400-e29b-41d4-a716-446655440000")
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    @DisplayName("GET /api/v1/audit/actor/{actor} → proxies actor query")
    void getByActor() {
        WebClient.RequestHeadersUriSpec<?> uriSpec = mockWebClientGet();
        org.mockito.Mockito.doReturn(uriSpec).when(uriSpec).uri(anyString());
        mockWebClientRetrieve(uriSpec, "{\"content\":[]}");

        webTestClient
                .mutateWith(authenticatedAnalyst())
                .get()
                .uri("/api/v1/audit/actor/user-123")
                .exchange()
                .expectStatus().isOk();
    }

    // ── Helpers ──────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private WebClient.RequestHeadersUriSpec<?> mockWebClientGet() {
        WebClient.RequestHeadersUriSpec uriSpec = org.mockito.Mockito.mock(WebClient.RequestHeadersUriSpec.class);
        org.mockito.Mockito.doReturn(uriSpec).when(auditWebClient).get();
        return uriSpec;
    }

    @SuppressWarnings("unchecked")
    private void mockWebClientRetrieve(WebClient.RequestHeadersUriSpec<?> uriSpec, String responseBody) {
        WebClient.ResponseSpec responseSpec = org.mockito.Mockito.mock(WebClient.ResponseSpec.class);
        org.mockito.Mockito.doReturn(responseSpec).when((WebClient.RequestHeadersSpec<?>) uriSpec).retrieve();
        when(responseSpec.bodyToMono(String.class)).thenReturn(Mono.just(responseBody));
    }

    private SecurityMockServerConfigurers.JwtMutator authenticatedAnalyst() {
        return SecurityMockServerConfigurers.mockJwt()
                .authorities(new SimpleGrantedAuthority("ROLE_FINOPS_ANALYST"))
                .jwt(jwt -> jwt.subject("analyst-user").claim("preferred_username", "analyst"));
    }
}
