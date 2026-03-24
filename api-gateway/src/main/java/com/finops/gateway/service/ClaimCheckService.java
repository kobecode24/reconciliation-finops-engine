package com.finops.gateway.service;

import com.finops.gateway.exception.StorageException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import software.amazon.awssdk.core.async.AsyncRequestBody;
import software.amazon.awssdk.services.s3.S3AsyncClient;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.net.URL;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * Claim-Check pattern — streams the batch file to MinIO via S3AsyncClient
 * and returns the object key (the "claim check" published to Kafka).
 *
 * Uses fully reactive Flux<DataBuffer> → AsyncRequestBody.fromPublisher()
 * to avoid buffering the entire file in memory.
 *
 * Object key format: batches/YYYY/MM/DD/{batchId}/{originalFilename}
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ClaimCheckService {

    private static final Duration PRESIGN_EXPIRY = Duration.ofMinutes(15);

    private final S3AsyncClient s3AsyncClient;
    private final S3Presigner s3Presigner;

    @Value("${minio.bucket}")
    private String bucket;

    /**
     * Streams a file to MinIO and returns the object key.
     * The reactive stream ensures flat memory usage (only 4-8KB chunks in flight).
     *
     * @param filePart the uploaded file as a reactive FilePart
     * @param batchId  unique batch identifier
     * @param fileSize the content-length from headers (for S3 ContentLength)
     * @return Mono<String> — the MinIO object key (the "claim check")
     */
    public Mono<String> uploadFile(FilePart filePart, UUID batchId, long fileSize) {
        String objectKey = buildObjectKey(batchId, filePart.filename());

        PutObjectRequest putRequest = PutObjectRequest.builder()
                .bucket(bucket)
                .key(objectKey)
                .contentType(resolveContentType(filePart.filename()))
                .contentLength(fileSize)
                .build();

        // Bridge WebFlux Flux<DataBuffer> → AWS SDK AsyncRequestBody
        AsyncRequestBody asyncBody = AsyncRequestBody.fromPublisher(
                filePart.content()
                        .map(dataBuffer -> {
                            ByteBuffer byteBuffer = dataBuffer.toByteBuffer();
                            DataBufferUtils.release(dataBuffer);
                            return byteBuffer;
                        })
        );

        return Mono.fromFuture(s3AsyncClient.putObject(putRequest, asyncBody))
                .doOnSuccess(resp -> log.info(
                        "File streamed to MinIO: bucket={}, key={}, size={} bytes",
                        bucket, objectKey, fileSize))
                .doOnError(err -> log.error(
                        "Failed to stream file to MinIO: bucket={}, key={}",
                        bucket, objectKey, err))
                .map(resp -> objectKey)
                .onErrorMap(ex -> new StorageException(
                        "Failed to upload file '" + filePart.filename() + "' to storage", ex));
    }

    /**
     * Builds a date-partitioned object key for organized MinIO storage.
     * Format: batches/2026/03/04/{batchId}/transactions.csv
     */
    String buildObjectKey(UUID batchId, String originalFilename) {
        String datePath = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy/MM/dd"));
        String safeName = originalFilename != null ? originalFilename : "upload";
        return String.format("batches/%s/%s/%s", datePath, batchId, safeName);
    }

    private String resolveContentType(String filename) {
        if (filename == null) return "application/octet-stream";
        if (filename.endsWith(".csv")) return "text/csv";
        if (filename.endsWith(".xlsx")) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        if (filename.endsWith(".xls")) return "application/vnd.ms-excel";
        return "application/octet-stream";
    }

    // ── Pre-Signed URL Support ─────────────────────────────────────

    /**
     * Generates a pre-signed PUT URL for direct client-to-MinIO upload.
     *
     * <p>The presigner operates entirely in-memory — it computes HMAC-SHA256
     * signatures without making any network calls. Response time is < 1ms.
     *
     * <p>The client must include the header:
     * {@code x-amz-content-sha256: UNSIGNED-PAYLOAD}
     * when uploading to the pre-signed URL.
     *
     * @param batchId  unique batch identifier
     * @param filename original filename (for object key construction)
     * @return a record containing the pre-signed URL, object key, and expiration
     */
    public PresignResult presignPutObject(UUID batchId, String filename) {
        String objectKey = buildObjectKey(batchId, filename);
        String contentType = resolveContentType(filename);

        PutObjectRequest putRequest = PutObjectRequest.builder()
                .bucket(bucket)
                .key(objectKey)
                .contentType(contentType)
                .build();

        PutObjectPresignRequest presignRequest = PutObjectPresignRequest.builder()
                .signatureDuration(PRESIGN_EXPIRY)
                .putObjectRequest(putRequest)
                .build();

        PresignedPutObjectRequest presigned = s3Presigner.presignPutObject(presignRequest);

        URL url = presigned.url();
        Instant expiresAt = Instant.now().plus(PRESIGN_EXPIRY);

        log.info("Pre-signed PUT URL generated: bucket={}, key={}, expiresAt={}",
                bucket, objectKey, expiresAt);

        return new PresignResult(url.toString(), objectKey, expiresAt);
    }

    /**
     * Result of a pre-sign operation. Immutable value object.
     */
    public record PresignResult(String presignedUrl, String objectKey, Instant expiresAt) {
    }
}
