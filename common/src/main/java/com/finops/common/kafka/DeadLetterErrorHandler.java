package com.finops.common.kafka;

import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.kafka.support.converter.ConversionException;

/**
 * Error handling for every consumer: retry with growing pauses, then move the message to
 * {@code <topic>-dlt} and go on. Messages that are not valid JSON are not retried.
 *
 * <p>Counts moved messages in {@code finops.dlq.received}, which the alert rules watch.
 */
public final class DeadLetterErrorHandler {

    public static final String SUFFIX = "-dlt";

    private DeadLetterErrorHandler() {
    }

    public static DefaultErrorHandler create(KafkaOperations<?, ?> kafka, MeterRegistry metrics) {
        // Partition -1: the dead-letter topic may have fewer partitions than the original
        var publisher = new DeadLetterPublishingRecoverer(kafka,
                (record, e) -> new TopicPartition(record.topic() + SUFFIX, -1));

        var backOff = new ExponentialBackOffWithMaxRetries(4);
        backOff.setInitialInterval(500);
        backOff.setMultiplier(3);

        var handler = new DefaultErrorHandler((record, e) -> {
            publisher.accept(record, e);
            metrics.counter("finops.dlq.received", "topic", record.topic()).increment();
        }, backOff);
        handler.addNotRetryableExceptions(ConversionException.class);
        return handler;
    }
}
