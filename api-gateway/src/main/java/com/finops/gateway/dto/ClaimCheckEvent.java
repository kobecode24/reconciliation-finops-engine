package com.finops.gateway.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Claim-Check event: tells the worker where the uploaded file is, never the file itself.
 *
 * @param tenantId  the uploader's organization
 * @param accountId account the statement belongs to; null for a file that holds both sides
 * @param side      BANK or ERP; null for a file that holds both sides
 */
public record ClaimCheckEvent(
        UUID batchId,
        String tenantId,
        String fileName,
        String fileType,
        long fileSizeBytes,
        String objectKey,
        String uploadedBy,
        Instant uploadedAt,
        UUID accountId,
        String side,
        BigDecimal openingBalance,
        BigDecimal closingBalance
) {
}
