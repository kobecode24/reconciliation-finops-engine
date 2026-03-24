package com.finops.gateway.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Response returned after a successful batch file upload.
 * Contains the batch tracking ID and MinIO object reference.
 */
public record BatchUploadResponse(
        UUID batchId,
        String fileName,
        String objectKey,
        String status,
        Instant uploadedAt
) {
    public static BatchUploadResponse of(UUID batchId, String fileName, String objectKey) {
        return new BatchUploadResponse(
                batchId, fileName, objectKey, "PENDING", Instant.now());
    }
}
