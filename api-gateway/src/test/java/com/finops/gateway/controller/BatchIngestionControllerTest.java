package com.finops.gateway.controller;

import com.finops.gateway.config.SecurityConfig;
import com.finops.gateway.dto.ClaimCheckEvent;
import com.finops.gateway.service.ClaimCheckService;
import com.finops.gateway.service.EventPublisherService;
import com.finops.gateway.service.FileValidationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * WebFlux integration test for BatchIngestionController.
 * Uses WebTestClient instead of MockMvc.
 */
@WebFluxTest(BatchIngestionController.class)
@Import(SecurityConfig.class)
class BatchIngestionControllerTest {

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private FileValidationService fileValidationService;

    @MockitoBean
    private ClaimCheckService claimCheckService;

    @MockitoBean
    private EventPublisherService eventPublisherService;

    @Test
    @DisplayName("POST /api/v1/batches should return 202 Accepted with batch info")
    void shouldUploadBatchSuccessfully() {
        // Arrange
        String objectKey = "batches/2026/03/03/test-id/transactions.csv";
        when(claimCheckService.uploadFile(any(), any(UUID.class), anyLong()))
                .thenReturn(Mono.just(objectKey));
        when(fileValidationService.extractFileType(anyString()))
                .thenReturn("CSV");
        when(eventPublisherService.publishBatchIngestionEvent(any(ClaimCheckEvent.class)))
                .thenReturn(Mono.empty());

        MultipartBodyBuilder builder = new MultipartBodyBuilder();
        builder.part("file", new ByteArrayResource("ref,amount\nTX001,100.50".getBytes()) {
            @Override
            public String getFilename() {
                return "transactions.csv";
            }
        }).contentType(MediaType.parseMediaType("text/csv"));

        // Act & Assert
        webTestClient
                .mutateWith(SecurityMockServerConfigurers.mockJwt()
                        .authorities(new SimpleGrantedAuthority("ROLE_FINOPS_ANALYST"))
                        .jwt(jwt -> jwt
                                .subject("user-123")
                                .claim("preferred_username", "testuser")))
                .post()
                .uri("/api/v1/batches")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .bodyValue(builder.build())
                .exchange()
                .expectStatus().isAccepted()
                .expectBody()
                .jsonPath("$.batchId").exists()
                .jsonPath("$.fileName").isEqualTo("transactions.csv")
                .jsonPath("$.objectKey").isEqualTo(objectKey)
                .jsonPath("$.status").isEqualTo("PENDING");

        verify(fileValidationService).validate(any());
        verify(claimCheckService).uploadFile(any(), any(UUID.class), anyLong());
        verify(eventPublisherService).publishBatchIngestionEvent(any(ClaimCheckEvent.class));
    }

    @Test
    @DisplayName("POST /api/v1/batches without auth should be rejected (401 Unauthorized)")
    void shouldRejectUnauthenticatedRequest() {
        MultipartBodyBuilder builder = new MultipartBodyBuilder();
        builder.part("file", new ByteArrayResource("data".getBytes()) {
            @Override
            public String getFilename() {
                return "test.csv";
            }
        }).contentType(MediaType.parseMediaType("text/csv"));

        webTestClient
                .post()
                .uri("/api/v1/batches")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .bodyValue(builder.build())
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    @DisplayName("POST /api/v1/batches/initiate should return pre-signed URL")
    void shouldReturnPresignedUrl() {
        // Arrange
        String presignedUrl = "http://localhost:9000/finops-batches/key?X-Amz-Signature=abc";
        String objectKey = "batches/2026/03/04/test-id/report.csv";
        java.time.Instant expiresAt = java.time.Instant.now().plusSeconds(900);

        when(claimCheckService.presignPutObject(any(UUID.class), eq("report.csv")))
                .thenReturn(new ClaimCheckService.PresignResult(presignedUrl, objectKey, expiresAt));
        when(fileValidationService.extractFileType("report.csv")).thenReturn("CSV");
        when(eventPublisherService.publishBatchIngestionEvent(any(ClaimCheckEvent.class)))
                .thenReturn(Mono.empty());

        // Act & Assert
        webTestClient
                .mutateWith(SecurityMockServerConfigurers.mockJwt()
                        .authorities(new SimpleGrantedAuthority("ROLE_FINOPS_ANALYST"))
                        .jwt(jwt -> jwt
                                .subject("user-456")
                                .claim("preferred_username", "analyst")))
                .post()
                .uri("/api/v1/batches/initiate")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"filename\": \"report.csv\", \"sizeBytes\": 2048}")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.batchId").exists()
                .jsonPath("$.presignedUrl").isEqualTo(presignedUrl)
                .jsonPath("$.objectKey").isEqualTo(objectKey)
                .jsonPath("$.status").isEqualTo("AWAITING_UPLOAD");
    }

    @Test
    @DisplayName("POST /api/v1/batches/initiate with invalid extension should be rejected")
    void shouldRejectInvalidFileExtension() {
        doThrow(new com.finops.gateway.exception.FileValidationException("Unsupported file extension '.txt'"))
                .when(fileValidationService).validateFilename("malware.txt");

        webTestClient
                .mutateWith(SecurityMockServerConfigurers.mockJwt()
                        .authorities(new SimpleGrantedAuthority("ROLE_FINOPS_ANALYST"))
                        .jwt(jwt -> jwt
                                .subject("user-789")
                                .claim("preferred_username", "hacker")))
                .post()
                .uri("/api/v1/batches/initiate")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"filename\": \"malware.txt\", \"sizeBytes\": 999}")
                .exchange()
                .expectStatus().isBadRequest();
    }
}
