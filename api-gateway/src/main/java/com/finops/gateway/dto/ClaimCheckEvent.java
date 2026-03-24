package com.finops.gateway.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Claim-Check event published to Kafka after file upload.
 * Contains the MinIO object key (the "claim check") — NOT the file content.
 * The Reconciliation Worker uses this reference to retrieve the file from MinIO.
 */
public record ClaimCheckEvent(
        UUID batchId,
        String fileName,
        String fileType,
        long fileSizeBytes,
        String objectKey,
        String uploadedBy,
        Instant uploadedAt
) {
    public static ClaimCheckEvent of(UUID batchId, String fileName, String fileType,
                                      long fileSizeBytes, String objectKey, String uploadedBy) {
        return new ClaimCheckEvent(
                batchId, fileName, fileType, fileSizeBytes, objectKey, uploadedBy, Instant.now());
    }
}
