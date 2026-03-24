package com.finops.gateway.service;

import com.finops.gateway.exception.StorageException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.codec.multipart.FilePart;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import software.amazon.awssdk.core.async.AsyncRequestBody;
import software.amazon.awssdk.services.s3.S3AsyncClient;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.lang.reflect.Field;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Unit tests for ClaimCheckService — verifies S3 upload, object key generation,
 * and error handling without a live MinIO instance.
 */
@ExtendWith(MockitoExtension.class)
class ClaimCheckServiceTest {

    @Mock
    private S3AsyncClient s3AsyncClient;

    @Mock
    private S3Presigner s3Presigner;

    @Mock
    private FilePart filePart;

    @Mock
    private HttpHeaders headers;

    private ClaimCheckService claimCheckService;

    @BeforeEach
    void setUp() throws Exception {
        claimCheckService = new ClaimCheckService(s3AsyncClient, s3Presigner);
        // Set bucket field via reflection (avoids Spring context)
        Field bucketField = ClaimCheckService.class.getDeclaredField("bucket");
        bucketField.setAccessible(true);
        bucketField.set(claimCheckService, "finops-batches");
    }

    @Nested
    @DisplayName("uploadFile")
    class UploadFile {

        @Test
        @DisplayName("should upload file and return object key")
        void shouldUploadAndReturnObjectKey() {
            UUID batchId = UUID.randomUUID();
            byte[] content = "id,amount,date\n1,100.00,2026-01-01".getBytes(StandardCharsets.UTF_8);
            DataBuffer dataBuffer = new DefaultDataBufferFactory().wrap(content);

            when(filePart.filename()).thenReturn("transactions.csv");
            when(filePart.content()).thenReturn(Flux.just(dataBuffer));
            when(s3AsyncClient.putObject(any(PutObjectRequest.class), any(AsyncRequestBody.class)))
                    .thenReturn(CompletableFuture.completedFuture(PutObjectResponse.builder().build()));

            StepVerifier.create(claimCheckService.uploadFile(filePart, batchId, content.length))
                    .assertNext(objectKey -> {
                        assertThat(objectKey).startsWith("batches/");
                        assertThat(objectKey).contains(batchId.toString());
                        assertThat(objectKey).endsWith("/transactions.csv");
                    })
                    .verifyComplete();

            verify(s3AsyncClient).putObject(any(PutObjectRequest.class), any(AsyncRequestBody.class));
        }

        @Test
        @DisplayName("should wrap S3 errors in StorageException")
        void shouldWrapS3Errors() {
            UUID batchId = UUID.randomUUID();
            byte[] content = "data".getBytes(StandardCharsets.UTF_8);
            DataBuffer dataBuffer = new DefaultDataBufferFactory().wrap(content);

            when(filePart.filename()).thenReturn("transactions.csv");
            when(filePart.content()).thenReturn(Flux.just(dataBuffer));
            when(s3AsyncClient.putObject(any(PutObjectRequest.class), any(AsyncRequestBody.class)))
                    .thenReturn(CompletableFuture.failedFuture(
                            new RuntimeException("S3 connection refused")));

            StepVerifier.create(claimCheckService.uploadFile(filePart, batchId, content.length))
                    .expectError(StorageException.class)
                    .verify();
        }
    }

    @Nested
    @DisplayName("buildObjectKey")
    class BuildObjectKey {

        @Test
        @DisplayName("should include date partition and batch ID")
        void shouldBuildDatePartitionedKey() {
            UUID batchId = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
            String key = claimCheckService.buildObjectKey(batchId, "transactions.csv");

            assertThat(key).startsWith("batches/");
            assertThat(key).contains("550e8400-e29b-41d4-a716-446655440000");
            assertThat(key).endsWith("/transactions.csv");
            // Format: batches/YYYY/MM/DD/batchId/filename
            assertThat(key.split("/")).hasSize(6);
        }

        @Test
        @DisplayName("should handle null filename with default")
        void shouldHandleNullFilename() {
            UUID batchId = UUID.randomUUID();
            String key = claimCheckService.buildObjectKey(batchId, null);

            assertThat(key).endsWith("/upload");
        }
    }

    @Nested
    @DisplayName("presignPutObject")
    class PresignPutObject {

        @Test
        @DisplayName("should generate pre-signed PUT URL with correct object key")
        void shouldGeneratePresignedUrl() throws MalformedURLException {
            UUID batchId = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
            String filename = "transactions.csv";

            PresignedPutObjectRequest mockPresigned = mock(PresignedPutObjectRequest.class);
            when(mockPresigned.url()).thenReturn(new URL("http://localhost:9000/finops-batches/test-key?X-Amz-Signature=abc123"));
            when(s3Presigner.presignPutObject(any(PutObjectPresignRequest.class)))
                    .thenReturn(mockPresigned);

            ClaimCheckService.PresignResult result = claimCheckService.presignPutObject(batchId, filename);

            assertThat(result.presignedUrl()).contains("localhost:9000");
            assertThat(result.objectKey()).startsWith("batches/");
            assertThat(result.objectKey()).contains(batchId.toString());
            assertThat(result.objectKey()).endsWith("/transactions.csv");
            assertThat(result.expiresAt()).isAfter(Instant.now());

            verify(s3Presigner).presignPutObject(any(PutObjectPresignRequest.class));
        }

        @Test
        @DisplayName("should handle null filename with default object key")
        void shouldHandleNullFilename() throws MalformedURLException {
            UUID batchId = UUID.randomUUID();

            PresignedPutObjectRequest mockPresigned = mock(PresignedPutObjectRequest.class);
            when(mockPresigned.url()).thenReturn(new URL("http://localhost:9000/finops-batches/test-key"));
            when(s3Presigner.presignPutObject(any(PutObjectPresignRequest.class)))
                    .thenReturn(mockPresigned);

            ClaimCheckService.PresignResult result = claimCheckService.presignPutObject(batchId, null);

            assertThat(result.objectKey()).endsWith("/upload");
        }
    }
}
