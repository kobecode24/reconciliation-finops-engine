package com.finops.worker.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/**
 * Separation of Duties (SoD) validator — enforces the four-eyes principle.
 *
 * <p><strong>SOX 404 Compliance:</strong> The person who uploaded the batch
 * MUST NOT be the person who approves AI suggestions. This prevents a single
 * actor from both creating and blessing fraudulent transactions.
 *
 * <p><strong>FAIL-CLOSED Design (Report 1 — Fact-Checked):</strong>
 * If {@code uploaderId} is null or blank, the validation REJECTS the approval.
 * A fail-open design ({@code if (uploaderId != null && ...)}) would silently
 * allow approval of batches with no traceable uploader — a SOX violation.
 *
 * @see com.finops.worker.config.SecurityConfig
 */
@Service
@Slf4j
public class SeparationOfDutiesValidator {

    @Value("${reconciliation.sod.enabled:true}")
    private boolean sodEnabled;

    /**
     * Validates that the reviewer is NOT the same person who uploaded the batch.
     *
     * @param uploaderId the Keycloak subject ID of the batch uploader
     * @param reviewerId the Keycloak subject ID of the current reviewer (from JWT)
     * @throws AccessDeniedException if SoD is violated or uploaderId is untraceable
     */
    public void validateReviewer(String uploaderId, String reviewerId) {
        if (!sodEnabled) {
            log.warn("SoD bypass enabled — development mode only. Set reconciliation.sod.enabled=true for production.");
            return;
        }

        // FAIL-CLOSED: reject if uploaderId is null (Report 1 remediation)
        // A null uploaderId means we cannot verify who uploaded the batch,
        // which makes four-eyes verification impossible.
        if (uploaderId == null || uploaderId.isBlank()) {
            log.error("SoD FAIL-CLOSED: batch has no traceable uploader. reviewerId={}", reviewerId);
            throw new AccessDeniedException(
                "SOX 404 violation: batch has no traceable uploader. " +
                "Cannot verify separation of duties. uploaderId=null");
        }

        if (reviewerId == null || reviewerId.isBlank()) {
            log.error("SoD FAIL-CLOSED: reviewer has no identity. uploaderId={}", uploaderId);
            throw new AccessDeniedException(
                "SOX 404 violation: reviewer identity is missing. Cannot verify separation of duties.");
        }

        if (uploaderId.equals(reviewerId)) {
            log.warn("SoD violation blocked: uploaderId={} == reviewerId={}", uploaderId, reviewerId);
            throw new AccessDeniedException(
                "SOX 404 violation: uploader and reviewer must be different persons. " +
                "Uploader=" + uploaderId + ", Reviewer=" + reviewerId);
        }

        log.debug("SoD validated: uploaderId={}, reviewerId={}", uploaderId, reviewerId);
    }
}
