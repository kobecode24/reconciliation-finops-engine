package com.finops.gateway.integration;

import com.finops.gateway.config.KeycloakJwtRoleConverter;
import com.finops.gateway.config.SecurityConfig;
import com.finops.gateway.controller.BatchIngestionController;
import com.finops.gateway.dto.ClaimCheckEvent;
import com.finops.gateway.service.ClaimCheckService;
import com.finops.gateway.service.EventPublisherService;
import com.finops.gateway.service.FileValidationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.WebFluxTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Integration test for the full batch ingestion flow through the API Gateway.
 *
 * <p>Validates the complete request lifecycle:
 * <ol>
 *   <li>JWT authentication + RBAC role check</li>
 *   <li>File validation (type extraction)</li>
 *   <li>MinIO upload via ClaimCheckService</li>
 *   <li>Kafka event publishing</li>
 *   <li>Response construction</li>
 * </ol>
 *
 * <p>Also validates security boundaries:
 * <ul>
 *   <li>Unauthenticated requests → 401</li>
 *   <li>Wrong role (auditor uploading) → 403</li>
 *   <li>Analyst role → 202 Accepted</li>
 *   <li>Admin role → 202 Accepted</li>
 * </ul>
 */
@WebFluxTest(BatchIngestionController.class)
@Import({SecurityConfig.class, KeycloakJwtRoleConverter.class})
public class BatchIngestionIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private ClaimCheckService claimCheckService;

    @MockitoBean
    private FileValidationService fileValidationService;

    @MockitoBean
    private EventPublisherService eventPublisherService;

    // ── Authentication & Authorization Tests ──────────────────

    @Test
    @DisplayName("Unauthenticated request should return 401 Unauthorized")
    void shouldReturn401ForUnauthenticatedUpload() {
        MultipartBodyBuilder builder = createCsvUploadBody("test.csv");

        webTestClient
                .post()
                .uri("/api/v1/batches")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .bodyValue(builder.build())
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    @DisplayName("Auditor role should be forbidden from uploading (403)")
    void shouldReturn403ForAuditorUpload() {
        MultipartBodyBuilder builder = createCsvUploadBody("transactions.csv");

        webTestClient
                .mutateWith(SecurityMockServerConfigurers.mockJwt()
                        .authorities(new SimpleGrantedAuthority("ROLE_FINOPS_AUDITOR"))
                        .jwt(jwt -> jwt
                                .subject("auditor-001")
                                .claim("preferred_username", "auditor")))
                .post()
                .uri("/api/v1/batches")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .bodyValue(builder.build())
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    @DisplayName("Admin role should be allowed to upload (202)")
    void shouldReturn202ForAdminUpload() {
        // Arrange
        String objectKey = "batches/2026/03/05/test-id/admin-upload.csv";
        when(claimCheckService.uploadFile(any(), any(UUID.class), anyLong()))
                .thenReturn(Mono.just(objectKey));
        when(fileValidationService.extractFileType(anyString()))
                .thenReturn("CSV");
        when(eventPublisherService.publishBatchIngestionEvent(any(ClaimCheckEvent.class)))
                .thenReturn(Mono.empty());

        MultipartBodyBuilder builder = createCsvUploadBody("admin-upload.csv");

        // Act & Assert
        webTestClient
                .mutateWith(SecurityMockServerConfigurers.mockJwt()
                        .authorities(new SimpleGrantedAuthority("ROLE_FINOPS_ADMIN"))
                        .jwt(jwt -> jwt
                                .subject("admin-001")
                                .claim("preferred_username", "admin")))
                .post()
                .uri("/api/v1/batches")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .bodyValue(builder.build())
                .exchange()
                .expectStatus().isAccepted()
                .expectBody()
                .jsonPath("$.batchId").isNotEmpty()
                .jsonPath("$.status").isEqualTo("PENDING");
    }

    // ── Full Lifecycle Test ──────────────────────────────────

    @Test
    @DisplayName("Analyst upload should flow through validation → MinIO → Kafka → 202")
    void shouldCompleteFullIngestionLifecycle() {
        // Arrange
        String objectKey = "batches/2026/03/05/batch-id/lifecycle-test.csv";
        when(claimCheckService.uploadFile(any(), any(UUID.class), anyLong()))
                .thenReturn(Mono.just(objectKey));
        when(fileValidationService.extractFileType("lifecycle-test.csv"))
                .thenReturn("CSV");
        when(eventPublisherService.publishBatchIngestionEvent(any(ClaimCheckEvent.class)))
                .thenReturn(Mono.empty());

        MultipartBodyBuilder builder = createCsvUploadBody("lifecycle-test.csv");

        // Act
        webTestClient
                .mutateWith(SecurityMockServerConfigurers.mockJwt()
                        .authorities(new SimpleGrantedAuthority("ROLE_FINOPS_ANALYST"))
                        .jwt(jwt -> jwt
                                .subject("analyst-001")
                                .claim("preferred_username", "analyst")))
                .post()
                .uri("/api/v1/batches")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .bodyValue(builder.build())
                .exchange()
                .expectStatus().isAccepted()
                .expectBody()
                .jsonPath("$.batchId").isNotEmpty()
                .jsonPath("$.objectKey").isEqualTo(objectKey)
                .jsonPath("$.status").isEqualTo("PENDING");

        // Assert: full service chain was invoked
        verify(fileValidationService).extractFileType("lifecycle-test.csv");
        verify(claimCheckService).uploadFile(any(), any(UUID.class), anyLong());
        verify(eventPublisherService).publishBatchIngestionEvent(any(ClaimCheckEvent.class));
    }

    // ── Pre-Signed URL Endpoint Authorization ────────────────

    @Test
    @DisplayName("Auditor role should be forbidden from initiating pre-signed uploads (403)")
    void shouldReturn403ForAuditorPreSignedUpload() {
        webTestClient
                .mutateWith(SecurityMockServerConfigurers.mockJwt()
                        .authorities(new SimpleGrantedAuthority("ROLE_FINOPS_AUDITOR"))
                        .jwt(jwt -> jwt
                                .subject("auditor-002")
                                .claim("preferred_username", "auditor")))
                .post()
                .uri("/api/v1/batches/initiate")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"filename\":\"data.csv\",\"sizeBytes\":1024}")
                .exchange()
                .expectStatus().isForbidden();
    }

    // ── Helper Methods ───────────────────────────────────────

    private MultipartBodyBuilder createCsvUploadBody(String filename) {
        MultipartBodyBuilder builder = new MultipartBodyBuilder();
        builder.part("file", new ByteArrayResource("ref,amount\nTX001,100.50".getBytes()) {
            @Override
            public String getFilename() {
                return filename;
            }
        }).contentType(MediaType.parseMediaType("text/csv"));
        return builder;
    }
}

