package com.finops.gateway.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Response returned when a client initiates a Pre-Signed URL upload.
 *
 * <p>The client uses the {@code presignedUrl} to upload the file directly
 * to MinIO, bypassing the API Gateway entirely. This decoupling ensures
 * sub-50ms Gateway response times regardless of file size.
 *
 * <p>Flow:
 * <ol>
 *   <li>Client → POST /api/v1/batches/initiate (metadata only)</li>
 *   <li>Gateway → generates pre-signed PUT URL + creates batch record</li>
 *   <li>Client → PUT file directly to MinIO using presignedUrl</li>
 *   <li>Client must include header: {@code x-amz-content-sha256: UNSIGNED-PAYLOAD}</li>
 * </ol>
 */
public record UploadTicket(
        UUID batchId,
        String presignedUrl,
        String objectKey,
        Instant expiresAt,
        String status
) {
    public static UploadTicket of(UUID batchId, String presignedUrl, String objectKey, Instant expiresAt) {
        return new UploadTicket(batchId, presignedUrl, objectKey, expiresAt, "AWAITING_UPLOAD");
    }
}
