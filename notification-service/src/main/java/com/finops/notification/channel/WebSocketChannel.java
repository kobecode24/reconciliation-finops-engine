package com.finops.notification.channel;

import com.finops.notification.config.WebSocketConfig;
import com.finops.notification.event.NotificationEvent;
import com.finops.notification.event.NotificationMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * Shows every notification in the dashboards of the tenant.
 *
 * <p>Each channel reads the topic with its own consumer group. If the mail server is down, only
 * the emails are retried and nothing is shown or posted twice.
 */
@Component
@RequiredArgsConstructor
public class WebSocketChannel {

    private final SimpMessagingTemplate messaging;

    @KafkaListener(topics = "finops.notification.events", groupId = "notification-websocket")
    public void send(NotificationEvent event) {
        messaging.convertAndSend(WebSocketConfig.topicOf(event.tenantId()), NotificationMessage.of(event));
    }
}
