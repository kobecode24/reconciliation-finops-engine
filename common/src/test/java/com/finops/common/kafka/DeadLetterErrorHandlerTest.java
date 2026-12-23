package com.finops.common.kafka;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.converter.ConversionException;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeadLetterErrorHandlerTest {

    @Test
    void unreadableMessageIsPutAsideAtOnceAndCounted() {
        KafkaOperations<Object, Object> kafka = mock();
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(null));
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        ConsumerRecord<Object, Object> record = new ConsumerRecord<>("events", 2, 7, "key", "no json");

        DeadLetterErrorHandler.create(kafka, metrics).handleRemaining(new ConversionException("no json", null), List.of(record),
                mock(Consumer.class), mock(MessageListenerContainer.class));

        ArgumentCaptor<ProducerRecord<Object, Object>> sent = ArgumentCaptor.captor();
        verify(kafka).send(sent.capture());
        assertThat(sent.getValue().topic()).isEqualTo("events-dlt");
        assertThat(sent.getValue().partition()).as("the dead-letter topic may have fewer partitions").isNull();
        assertThat(metrics.counter("finops.dlq.received", "topic", "events").count()).isEqualTo(1);
    }
}
