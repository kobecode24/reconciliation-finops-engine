package com.finops.notification.channel;

import com.finops.notification.event.NotificationEvent;
import com.finops.notification.event.NotificationMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/** Informs the person who started the work. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty("notification.email.enabled")
public class EmailChannel {

    private final JavaMailSender mailSender;

    @Value("${notification.email.from}")
    private String from;

    @Value("${notification.dashboard-url}")
    private String dashboardUrl;

    @KafkaListener(topics = "finops.notification.events", groupId = "notification-email")
    public void send(NotificationEvent event) {
        if (event.recipientEmail() == null) {
            return;
        }
        NotificationMessage message = NotificationMessage.of(event);
        SimpleMailMessage mail = new SimpleMailMessage();
        mail.setFrom(from);
        mail.setTo(event.recipientEmail());
        mail.setSubject("[FinOps] " + message.title());
        mail.setText(message.message() + "\n\n" + dashboardUrl + message.path() + "\n");
        mailSender.send(mail);
    }
}
