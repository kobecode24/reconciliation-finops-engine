package com.finops.notification.channel;

import com.finops.notification.event.NotificationEvent;
import com.finops.notification.event.NotificationMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;

/** Posts to one Slack channel through an incoming webhook. */
@Component
@ConditionalOnProperty("notification.slack.enabled")
public class SlackChannel {

    private final RestClient slack;
    private final String dashboardUrl;

    public SlackChannel(RestClient.Builder builder,
                        @Value("${notification.slack.webhook-url}") String webhookUrl,
                        @Value("${notification.dashboard-url}") String dashboardUrl) {
        this.slack = builder.baseUrl(webhookUrl).build();
        this.dashboardUrl = dashboardUrl;
    }

    @KafkaListener(topics = "finops.notification.events", groupId = "notification-slack")
    public void send(NotificationEvent event) {
        NotificationMessage message = NotificationMessage.of(event);
        // File and account names come from users: escaped, they cannot add links or mentions
        String text = "%s *%s* (%s)\n%s\n<%s%s|Open>".formatted(message.severity().icon(), message.title(),
                event.tenantId(), escape(message.message()), dashboardUrl, message.path());
        slack.post()
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("text", text))
                .retrieve()
                .toBodilessEntity();
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
