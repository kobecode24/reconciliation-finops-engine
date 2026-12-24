package com.finops.gateway.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/** The topics that the gateway writes to. Created at the start if they are missing. */
@Configuration
public class KafkaTopicConfig {

    public static final String BATCH_INGESTION_TOPIC = "finops.batch.ingestion";
    public static final String AUDIT_EVENTS_TOPIC = "finops.audit.events";
    public static final String NOTIFICATION_EVENTS_TOPIC = "finops.notification.events";

    @Bean
    public NewTopic batchIngestionTopic() {
        return TopicBuilder.name(BATCH_INGESTION_TOPIC)
                .partitions(3)
                .build();
    }

    @Bean
    public NewTopic auditEventsTopic() {
        return TopicBuilder.name(AUDIT_EVENTS_TOPIC)
                .partitions(3)
                .build();
    }

    @Bean
    public NewTopic notificationEventsTopic() {
        return TopicBuilder.name(NOTIFICATION_EVENTS_TOPIC)
                .partitions(3)
                .build();
    }
}
