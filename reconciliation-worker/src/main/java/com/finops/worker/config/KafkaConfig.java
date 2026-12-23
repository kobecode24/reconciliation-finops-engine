package com.finops.worker.config;

import com.finops.common.kafka.DeadLetterErrorHandler;
import com.finops.worker.service.EventPublisher;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.support.converter.JacksonJsonMessageConverter;
import org.springframework.kafka.support.converter.RecordMessageConverter;
import tools.jackson.databind.json.JsonMapper;

@Configuration
public class KafkaConfig {

    /**
     * Created before the listeners start. A consumer that subscribes to a missing topic would
     * notice its creation only minutes later.
     */
    @Bean
    public KafkaAdmin.NewTopics topics() {
        return new KafkaAdmin.NewTopics(
                TopicBuilder.name("synthesis.files.generated").build(),
                TopicBuilder.name("synthesis.files.generated" + DeadLetterErrorHandler.SUFFIX).build(),
                TopicBuilder.name(EventPublisher.SYNTHESIS_FEEDBACK_TOPIC).build(),
                TopicBuilder.name("finops.batch.ingestion").partitions(3).build(),
                TopicBuilder.name("finops.batch.ingestion" + DeadLetterErrorHandler.SUFFIX).build(),
                TopicBuilder.name(EventPublisher.RUN_TOPIC).partitions(3).build(),
                TopicBuilder.name(EventPublisher.RUN_TOPIC + DeadLetterErrorHandler.SUFFIX).build());
    }

    /** Messages arrive as text and are parsed for the listener, so bad JSON reaches the error handler. */
    @Bean
    public RecordMessageConverter messageConverter(JsonMapper jsonMapper) {
        return new JacksonJsonMessageConverter(jsonMapper);
    }

    @Bean
    public CommonErrorHandler errorHandler(KafkaTemplate<String, String> kafka, MeterRegistry metrics) {
        return DeadLetterErrorHandler.create(kafka, metrics);
    }
}
