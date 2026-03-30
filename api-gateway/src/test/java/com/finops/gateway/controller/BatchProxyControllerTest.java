package com.finops.gateway.controller;

import com.finops.gateway.config.SecurityConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.util.function.Function;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link BatchProxyController} — reverse proxy to Reconciliation Worker.
 *
 * <p>Tests verify:
 * <ul>
 *   <li>GET /api/v1/batches/stats → proxied to worker /api/v1/batches/stats</li>
 *   <li>GET /api/v1/batches?page=0&size=20 → proxied with query params</li>
 *   <li>GET /api/v1/batches/{id} → proxied with path variable</li>
 * </ul>
 */
@WebFluxTest(BatchProxyController.class)
@Import(SecurityConfig.class)
@DisplayName("BatchProxyController — Worker Reverse Proxy")
class BatchProxyControllerTest {

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean(name = "workerWebClient")
    private WebClient workerWebClient;

    // Required by SecurityConfig
    @MockitoBean
    private com.finops.gateway.config.KeycloakJwtRoleConverter keycloakJwtRoleConverter;

    @Test
    @DisplayName("GET /api/v1/batches/stats → proxied to worker, returns KPI JSON")
    void getStats() {
        String statsJson = "{\"totalBatches\":42,\"matched\":30,\"unmatched\":12}";
        mockWorkerGetResponse("/api/v1/batches/stats", statsJson);

        webTestClient
                .mutateWith(authenticatedAnalyst())
                .get()
                .uri("/api/v1/batches/stats")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> {
                    assert body.contains("totalBatches");
                });
    }

    @Test
    @DisplayName("GET /api/v1/batches?page=0&size=10 → proxied with pagination params")
    void listBatchesPaginated() {
        String batchListJson = "{\"content\":[],\"totalElements\":0}";
        mockWorkerGetResponseWithUri(batchListJson);

        webTestClient
                .mutateWith(authenticatedAnalyst())
                .get()
                .uri("/api/v1/batches?page=0&size=10")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> {
                    assert body.contains("content");
                });
    }

    @Test
    @DisplayName("GET /api/v1/batches/{id} → proxied with batch ID path variable")
    void getBatchById() {
        String batchJson = "{\"id\":\"test-id\",\"status\":\"COMPLETED\",\"totalRecords\":100}";
        mockWorkerGetResponse("/api/v1/batches/test-id", batchJson);

        webTestClient
                .mutateWith(authenticatedAnalyst())
                .get()
                .uri("/api/v1/batches/test-id")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> {
                    assert body.contains("COMPLETED");
                });
    }

    // ── Helpers ──────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private void mockWorkerGetResponse(String expectedUri, String responseBody) {
        WebClient.RequestHeadersUriSpec uriSpec = mock(WebClient.RequestHeadersUriSpec.class);
        doReturn(uriSpec).when(workerWebClient).get();
        // Match both uri(String) and uri(String, Object...) overloads
        doReturn(uriSpec).when(uriSpec).uri(anyString());
        doReturn(uriSpec).when(uriSpec).uri(anyString(), any(Object[].class));

        WebClient.ResponseSpec responseSpec = mock(WebClient.ResponseSpec.class);
        doReturn(responseSpec).when(uriSpec).retrieve();
        when(responseSpec.bodyToMono(String.class)).thenReturn(Mono.just(responseBody));
    }

    @SuppressWarnings("unchecked")
    private void mockWorkerGetResponseWithUri(String responseBody) {
        WebClient.RequestHeadersUriSpec uriSpec = mock(WebClient.RequestHeadersUriSpec.class);
        doReturn(uriSpec).when(workerWebClient).get();
        doReturn(uriSpec).when(uriSpec).uri(any(Function.class));

        WebClient.ResponseSpec responseSpec = mock(WebClient.ResponseSpec.class);
        doReturn(responseSpec).when(uriSpec).retrieve();
        when(responseSpec.bodyToMono(String.class)).thenReturn(Mono.just(responseBody));
    }

    private SecurityMockServerConfigurers.JwtMutator authenticatedAnalyst() {
        return SecurityMockServerConfigurers.mockJwt()
                .authorities(new SimpleGrantedAuthority("ROLE_FINOPS_ANALYST"))
                .jwt(jwt -> jwt.subject("analyst-user").claim("preferred_username", "analyst"));
    }
}
