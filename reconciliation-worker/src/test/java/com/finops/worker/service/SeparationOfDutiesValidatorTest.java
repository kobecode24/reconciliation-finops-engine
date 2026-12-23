package com.finops.worker.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for Separation of Duties validator.
 *
 * <p>Tests the three critical paths:
 * <ol>
 *   <li>Same person → BLOCKED</li>
 *   <li>Different persons → ALLOWED</li>
 *   <li>Null uploaderId → BLOCKED (fail-closed, SOX 404)</li>
 * </ol>
 */
class SeparationOfDutiesValidatorTest {

    private SeparationOfDutiesValidator validator;

    @BeforeEach
    void setUp() throws Exception {
        validator = new SeparationOfDutiesValidator();
        // Enable SoD via reflection (since @Value doesn't work outside Spring)
        Field sodEnabled = SeparationOfDutiesValidator.class.getDeclaredField("sodEnabled");
        sodEnabled.setAccessible(true);
        sodEnabled.set(validator, true);
    }

    @Test
    @DisplayName("Same uploader and reviewer → AccessDeniedException")
    void samePersonBlocked() {
        assertThrows(AccessDeniedException.class, () ->
            validator.validateReviewer("user-123", "user-123"));
    }

    @Test
    @DisplayName("Different uploader and reviewer → No exception")
    void differentPersonsAllowed() {
        assertDoesNotThrow(() ->
            validator.validateReviewer("maker-001", "checker-002"));
    }

    @Test
    @DisplayName("Null uploaderId → AccessDeniedException (fail-closed)")
    void nullUploaderBlocked() {
        assertThrows(AccessDeniedException.class, () ->
            validator.validateReviewer(null, "checker-002"));
    }

    @Test
    @DisplayName("Blank uploaderId → AccessDeniedException (fail-closed)")
    void blankUploaderBlocked() {
        assertThrows(AccessDeniedException.class, () ->
            validator.validateReviewer("  ", "checker-002"));
    }

    @Test
    @DisplayName("SoD disabled → No exception even for same person")
    void sodDisabledBypasses() throws Exception {
        Field sodEnabled = SeparationOfDutiesValidator.class.getDeclaredField("sodEnabled");
        sodEnabled.setAccessible(true);
        sodEnabled.set(validator, false);

        assertDoesNotThrow(() ->
            validator.validateReviewer("user-123", "user-123"));
    }

    @Test
    @DisplayName("Null reviewerId → AccessDeniedException (fail-closed)")
    void nullReviewerBlocked() {
        assertThrows(AccessDeniedException.class, () ->
            validator.validateReviewer("maker-001", null));
    }
}
