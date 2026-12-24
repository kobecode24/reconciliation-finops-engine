package com.finops.common.kafka;

import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.common.TopicPartition;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.kafka.support.converter.ConversionException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.ExponentialBackOff;

import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;

/**
 * Error handling for every consumer: retry with growing pauses, then move the message to
 * {@code <topic>-dlt} and go on. Messages that are not valid JSON are not retried.
 *
 * <p>While the database or Temporal is away, no message can do anything about it. Then the consumer
 * tries again until it works, instead of moving one good message after the other.
 *
 * <p>Counts moved messages in {@code finops.dlq.received}, which the alert rules watch.
 */
public final class DeadLetterErrorHandler {

    public static final String SUFFIX = "-dlt";

    static final BackOff FOUR_MORE_TIMES = fourMoreTimes();
    static final BackOff UNTIL_IT_WORKS = untilItWorks();

    private DeadLetterErrorHandler() {
    }

    public static DefaultErrorHandler create(KafkaOperations<?, ?> kafka, MeterRegistry metrics) {
        // Partition -1: the dead-letter topic may have fewer partitions than the original
        var publisher = new DeadLetterPublishingRecoverer(kafka,
                (record, e) -> new TopicPartition(record.topic() + SUFFIX, -1));

        var handler = new DefaultErrorHandler((record, e) -> {
            publisher.accept(record, e);
            metrics.counter("finops.dlq.received", "topic", record.topic()).increment();
        }, FOUR_MORE_TIMES);
        handler.setBackOffFunction((record, e) -> systemIsAway(e) ? UNTIL_IT_WORKS : FOUR_MORE_TIMES);
        handler.addNotRetryableExceptions(ConversionException.class);
        return handler;
    }

    static boolean systemIsAway(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof CannotCreateTransactionException || cause instanceof DataAccessResourceFailureException
                    || cause instanceof TransientDataAccessException || cause instanceof RecoverableDataAccessException
                    || cause instanceof SQLTransientException || cause instanceof SQLRecoverableException
                    // PostgreSQL: connection lost, being switched off or starting, too many connections
                    || cause instanceof SQLException sql && String.valueOf(sql.getSQLState()).matches("08.*|57P.*|53.*")
                    // By name, because only one service talks to Temporal
                    || cause.getClass().getSimpleName().equals("StatusRuntimeException")
                    && String.valueOf(cause.getMessage()).matches("(?s)(UNAVAILABLE|DEADLINE_EXCEEDED).*")) {
                return true;
            }
        }
        return false;
    }

    private static BackOff fourMoreTimes() {
        var backOff = new ExponentialBackOffWithMaxRetries(4);
        backOff.setInitialInterval(500);
        backOff.setMultiplier(3);
        return backOff;
    }

    private static BackOff untilItWorks() {
        var backOff = new ExponentialBackOff(500, 2);
        backOff.setMaxInterval(10_000);
        return backOff;
    }
}
