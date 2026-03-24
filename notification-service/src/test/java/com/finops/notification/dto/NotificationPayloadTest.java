package com.finops.notification.dto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for NotificationPayload record factory methods.
 */
class NotificationPayloadTest {

    @Test
    @DisplayName("batchUpdate should set success severity for COMPLETED status")
    void shouldSetSuccessSeverity() {
        NotificationPayload payload = NotificationPayload.batchUpdate(
                "batch-123", "COMPLETED", "Batch completed successfully");

        assertThat(payload.type()).isEqualTo("BATCH_UPDATE");
        assertThat(payload.severity()).isEqualTo("success");
        assertThat(payload.batchId()).isEqualTo("batch-123");
        assertThat(payload.status()).isEqualTo("COMPLETED");
        assertThat(payload.timestamp()).isNotNull();
    }

    @Test
    @DisplayName("batchUpdate should set error severity for FAILED status")
    void shouldSetErrorSeverity() {
        NotificationPayload payload = NotificationPayload.batchUpdate(
                "batch-456", "FAILED", "Processing failed");

        assertThat(payload.severity()).isEqualTo("error");
    }

    @Test
    @DisplayName("batchUpdate should set info severity for PROCESSING status")
    void shouldSetInfoSeverity() {
        NotificationPayload payload = NotificationPayload.batchUpdate(
                "batch-789", "PROCESSING", "In progress");

        assertThat(payload.severity()).isEqualTo("info");
    }

    @Test
    @DisplayName("alert should create warning notification without batchId")
    void shouldCreateAlert() {
        NotificationPayload payload = NotificationPayload.alert(
                "System Alert", "High memory usage detected");

        assertThat(payload.type()).isEqualTo("ALERT");
        assertThat(payload.severity()).isEqualTo("warning");
        assertThat(payload.batchId()).isNull();
        assertThat(payload.title()).isEqualTo("System Alert");
    }
}
