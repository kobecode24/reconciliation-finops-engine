package com.finops.notification.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/**
 * Email notification service — sends alerts for critical events.
 * Uses Spring Mail with configurable SMTP (Mailhog for dev).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailNotificationService {

    private final JavaMailSender mailSender;

    @Value("${notification.email.from:noreply@finops.com}")
    private String fromAddress;

    /**
     * Sends an email notification.
     *
     * @param to      recipient email address
     * @param subject email subject
     * @param body    email body text
     */
    public void sendEmail(String to, String subject, String body) {
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(fromAddress);
            message.setTo(to);
            message.setSubject("[FinOps] " + subject);
            message.setText(body);

            mailSender.send(message);
            log.info("Email notification sent: to={}, subject={}", to, subject);

        } catch (Exception e) {
            log.error("Failed to send email: to={}, subject={}, error={}",
                    to, subject, e.getMessage());
            // Email failures are non-critical — don't propagate
        }
    }

    /**
     * Sends a batch completion notification email.
     */
    public void notifyBatchCompletion(String recipientEmail, String batchId,
                                       String status, int matched, int unmatched) {
        String subject = String.format("Batch %s — %s", batchId.substring(0, 8), status);
        String body = String.format("""
                Reconciliation Batch Report
                ═══════════════════════════
                Batch ID:     %s
                Status:       %s
                Matched:      %d
                Unmatched:    %d
                
                View details in the FinOps Dashboard.
                """, batchId, status, matched, unmatched);

        sendEmail(recipientEmail, subject, body);
    }
}
