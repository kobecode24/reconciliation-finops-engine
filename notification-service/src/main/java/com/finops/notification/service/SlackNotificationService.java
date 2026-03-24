package com.finops.notification.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

/**
 * Slack notification service — sends alerts to a Slack channel via Incoming Webhook.
 *
 * <p>Activated only when {@code notification.slack.enabled=true} is configured.
 * Uses RestTemplate to POST JSON to the Slack webhook URL.
 *
 * <p>Setup:
 * <ol>
 *   <li>Create a Slack App at <a href="https://api.slack.com/apps">api.slack.com</a></li>
 *   <li>Enable Incoming Webhooks → Add to channel</li>
 *   <li>Set {@code notification.slack.webhook-url} in application.yml</li>
 * </ol>
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "notification.slack.enabled", havingValue = "true", matchIfMissing = false)
public class SlackNotificationService {

    private final RestTemplate restTemplate;
    private final String webhookUrl;
    private final String channel;

    public SlackNotificationService(
            @Value("${notification.slack.webhook-url}") String webhookUrl,
            @Value("${notification.slack.channel:#finops-alerts}") String channel) {
        this.webhookUrl = webhookUrl;
        this.channel = channel;
        this.restTemplate = new RestTemplate();
    }

    /**
     * Sends a plain-text message to the configured Slack channel.
     */
    public void sendMessage(String message) {
        try {
            Map<String, String> payload = Map.of(
                    "channel", channel,
                    "text", message,
                    "username", "FinOps Bot",
                    "icon_emoji", ":money_with_wings:"
            );

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);

            HttpEntity<Map<String, String>> request = new HttpEntity<>(payload, headers);
            restTemplate.postForEntity(webhookUrl, request, String.class);

            log.info("Slack notification sent: channel={}", channel);
        } catch (Exception e) {
            log.error("Failed to send Slack message: {}", e.getMessage());
            // Slack failures are non-critical — don't propagate
        }
    }

    /**
     * Sends a batch completion notification to Slack with formatted block.
     */
    public void notifyBatchCompletion(String batchId, String status,
                                       int matched, int unmatched) {
        String emoji = "COMPLETED".equals(status) ? "✅" : "❌";
        String message = String.format("""
                %s *Reconciliation Batch %s*
                • *Status:* %s
                • *Matched:* %,d transactions
                • *Unmatched:* %,d transactions
                """, emoji, batchId.substring(0, 8), status, matched, unmatched);

        sendMessage(message);
    }

    /**
     * Sends a critical alert to Slack (e.g., circuit breaker open, workflow failure).
     */
    public void sendAlert(String severity, String component, String details) {
        String emoji = "CRITICAL".equals(severity) ? "🚨" : "⚠️";
        String message = String.format("""
                %s *[%s] %s Alert*
                %s
                """, emoji, severity, component, details);

        sendMessage(message);
    }
}

