package com.finops.notification.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link EmailNotificationService} — email notification dispatch.
 *
 * <p>Tests verify:
 * <ul>
 *   <li>Email composition with correct from/to/subject/body</li>
 *   <li>Batch completion email with stats</li>
 *   <li>SMTP failure resilience (exception caught, not propagated)</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("EmailNotificationService — SMTP Email Dispatch")
class EmailNotificationServiceTest {

    @Mock
    private JavaMailSender mailSender;

    @InjectMocks
    private EmailNotificationService emailService;

    @BeforeEach
    void setUp() throws Exception {
        // Set the fromAddress via reflection (it's a @Value-injected field)
        var fromField = EmailNotificationService.class.getDeclaredField("fromAddress");
        fromField.setAccessible(true);
        fromField.set(emailService, "noreply@finops.com");
    }

    @Test
    @DisplayName("sendEmail → creates SimpleMailMessage with correct fields")
    void sendEmailComposition() {
        emailService.sendEmail("analyst@corp.com", "Test Subject", "Test Body");

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());

        SimpleMailMessage msg = captor.getValue();
        assertThat(msg.getFrom()).isEqualTo("noreply@finops.com");
        assertThat(msg.getTo()).containsExactly("analyst@corp.com");
        assertThat(msg.getSubject()).isEqualTo("[FinOps] Test Subject");
        assertThat(msg.getText()).isEqualTo("Test Body");
    }

    @Test
    @DisplayName("notifyBatchCompletion → sends batch summary email with stats")
    void batchCompletionEmail() {
        emailService.notifyBatchCompletion(
                "manager@corp.com",
                "550e8400-e29b-41d4-a716-446655440000",
                "COMPLETED",
                42,
                8
        );

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());

        SimpleMailMessage msg = captor.getValue();
        assertThat(msg.getSubject()).contains("550e8400");  // truncated batch ID
        assertThat(msg.getSubject()).contains("COMPLETED");
        assertThat(msg.getText()).contains("Matched:      42");
        assertThat(msg.getText()).contains("Unmatched:    8");
    }

    @Test
    @DisplayName("SMTP failure → exception caught, does not propagate")
    void smtpFailureResilience() {
        doThrow(new RuntimeException("Connection refused"))
                .when(mailSender).send(any(SimpleMailMessage.class));

        // Should NOT throw — email failures are non-critical
        assertThatCode(() -> emailService.sendEmail("test@test.com", "Test", "Body"))
                .doesNotThrowAnyException();
    }
}
