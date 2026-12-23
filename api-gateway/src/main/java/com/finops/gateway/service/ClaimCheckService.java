package com.finops.gateway.service;

import com.finops.gateway.exception.StorageException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import software.amazon.awssdk.services.s3.S3AsyncClient;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * Claim-Check pattern: the browser uploads the file straight to object storage with a
 * pre-signed URL, and only its key travels through the gateway and Kafka.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ClaimCheckService {

    public static final Duration PRESIGN_EXPIRY = Duration.ofMinutes(15);

    private static final DateTimeFormatter DATE_PATH = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    private final S3AsyncClient s3AsyncClient;
    private final S3Presigner s3Presigner;

    @Value("${minio.bucket}")
    private String bucket;

    /**
     * Signs an upload of exactly {@code sizeBytes}. The size is part of the signature, so the
     * storage refuses a larger file even though the upload does not pass through the gateway.
     */
    public PresignResult presignPutObject(String tenant, UUID batchId, String filename, long sizeBytes) {
        String objectKey = "tenants/%s/batches/%s/%s/%s".formatted(
                tenant, LocalDate.now(ZoneOffset.UTC).format(DATE_PATH), batchId, filename);

        String url = s3Presigner.presignPutObject(presign -> presign
                        .signatureDuration(PRESIGN_EXPIRY)
                        .putObjectRequest(put -> put
                                .bucket(bucket)
                                .key(objectKey)
                                .contentLength(sizeBytes)))
                .url().toString();

        return new PresignResult(url, objectKey, Instant.now().plus(PRESIGN_EXPIRY));
    }

    /** @return the size of the stored file, or empty if it was not uploaded */
    public Mono<Long> uploadedSize(String objectKey) {
        return Mono.fromFuture(() -> s3AsyncClient.headObject(head -> head.bucket(bucket).key(objectKey)))
                .map(HeadObjectResponse::contentLength)
                .onErrorResume(NoSuchKeyException.class, e -> Mono.empty())
                .onErrorMap(e -> !(e instanceof StorageException),
                        e -> new StorageException("Could not check the uploaded file", e));
    }

    public record PresignResult(String presignedUrl, String objectKey, Instant expiresAt) {
    }
}
