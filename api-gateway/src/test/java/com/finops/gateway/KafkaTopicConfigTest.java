package com.finops.gateway;

import com.finops.gateway.config.KafkaTopicConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaTopicConfigTest {

    @Test
    @DisplayName("the cluster decides how many copies a topic has: with a fixed single copy, one lost broker stopped a third of the events")
    void numberOfCopies() {
        KafkaTopicConfig config = new KafkaTopicConfig();
        assertThat(List.of(config.batchIngestionTopic(), config.auditEventsTopic(), config.notificationEventsTopic()))
                .allSatisfy(topic -> assertThat(topic.replicationFactor()).isEqualTo((short) -1));
    }
}
