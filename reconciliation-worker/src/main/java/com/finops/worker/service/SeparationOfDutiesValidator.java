package com.finops.worker.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/**
 * Nobody approves matches in a file they uploaded. If it is not known who uploaded it or who is
 * asking, the answer is no.
 */
@Service
@Slf4j
public class SeparationOfDutiesValidator {

    @Value("${reconciliation.sod.enabled:true}")
    private boolean sodEnabled;

    /**
     * @param uploaderId user id of who uploaded the file
     * @param reviewerId user id of who wants to decide, from the token
     */
    public void validateReviewer(String uploaderId, String reviewerId) {
        if (!sodEnabled) {
            log.warn("One person may do everything, because reconciliation.sod.enabled is false. Only for local tests");
            return;
        }
        if (uploaderId == null || uploaderId.isBlank()) {
            throw denied("It is not known who uploaded this file, so nobody can approve it");
        }
        if (reviewerId == null || reviewerId.isBlank()) {
            throw denied("It is not known who you are");
        }
        if (uploaderId.equals(reviewerId)) {
            throw denied("You uploaded this file, so a second person has to decide");
        }
    }

    private static AccessDeniedException denied(String reason) {
        log.warn("Decision refused: {}", reason);
        return new AccessDeniedException(reason);
    }
}
