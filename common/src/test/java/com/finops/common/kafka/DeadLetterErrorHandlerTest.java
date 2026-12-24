package com.finops.common.kafka;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.converter.ConversionException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.util.backoff.BackOffExecution;

import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static com.finops.common.kafka.DeadLetterErrorHandler.FOUR_MORE_TIMES;
import static com.finops.common.kafka.DeadLetterErrorHandler.UNTIL_IT_WORKS;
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

    static List<Exception> outages() {
        return List.of(new CannotCreateTransactionException("Could not open JPA EntityManager for transaction"),
                new DataAccessResourceFailureException("Redis is away"),
                new SQLException("the database system is starting up", "57P03"),
                new IllegalStateException("Temporal", new StatusRuntimeException("UNAVAILABLE: io exception")));
    }

    @ParameterizedTest
    @MethodSource("outages")
    void messageWaitsUntilTheSystemIsBack(Exception outage) {
        assertThat(attempts(new ListenerExecutionFailedException("listener", outage), 60)).as("still trying after an hour").isEqualTo(60);
    }

    @Test
    void messageThatCannotWorkIsPutAsideAfterFiveAttempts() {
        assertThat(attempts(new ListenerExecutionFailedException("listener", new IllegalArgumentException("no such account")), 60)).isEqualTo(5);
    }

    /** How often a message is tried, at most {@code limit} times. The pauses are left out. */
    private static int attempts(Exception e, int limit) {
        BackOffExecution pauses = (DeadLetterErrorHandler.systemIsAway(e) ? UNTIL_IT_WORKS : FOUR_MORE_TIMES).start();
        int attempts = 1;
        while (attempts < limit) {
            long pause = pauses.nextBackOff();
            if (pause == BackOffExecution.STOP) {
                return attempts;
            }
            assertThat(pause).as("the broker must not think that the consumer died").isBetween(1L, 60_000L);
            attempts++;
        }
        return attempts;
    }

    /** Has the name of the one that Temporal's client throws. */
    private static class StatusRuntimeException extends RuntimeException {
        StatusRuntimeException(String message) {
            super(message);
        }
    }
}
