package com.finops.worker.service;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Sends the events of the outbox to Kafka.
 *
 * <p>Sending and deleting happen in one transaction that keeps the rows locked. If the worker
 * dies in between, the database releases them and the next worker sends them again. A consumer
 * can therefore see an event twice, but none is ever lost.
 */
@Slf4j
@Service
public class OutboxRelay {

    private static final int BATCH_SIZE = 200;
    private static final int MAX_DELAY_SECONDS = 600;

    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;
    private final TraceContext trace;

    public OutboxRelay(JdbcClient jdbc, KafkaTemplate<String, String> kafka, TransactionTemplate transaction,
                       TraceContext trace, MeterRegistry metrics) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.transaction = transaction;
        this.trace = trace;
        Gauge.builder("finops.outbox.pending", this::countPending)
                .description("Events that are not sent yet")
                .register(metrics);
        Gauge.builder("finops.outbox.oldest", this::ageOfOldest).baseUnit("seconds")
                .description("How long the oldest event has been waiting. A single one that cannot be sent is no backlog")
                .register(metrics);
    }

    @Scheduled(fixedDelayString = "${outbox.relay.interval:500}")
    public void relay() {
        while (Boolean.TRUE.equals(transaction.execute(status -> sendBatch()))) {
            log.debug("Outbox batch was full, continuing");
        }
    }

    /** @return true if there may be more events */
    private boolean sendBatch() {
        List<Event> events = jdbc.sql("""
                        SELECT id, topic, message_key, payload::text AS payload, retry_count, trace_parent FROM outbox_events
                        WHERE next_attempt_at <= now() ORDER BY created_at LIMIT :limit
                        FOR UPDATE SKIP LOCKED""")
                .param("limit", BATCH_SIZE)
                .query(Event.class).list();
        Set<String> unreachable = new HashSet<>();
        List<CompletableFuture<?>> sent = new ArrayList<>();
        events.forEach(event -> sent.add(send(event, unreachable)));
        boolean failed = false;
        for (int i = 0; i < events.size(); i++) {
            Event event = events.get(i);
            try {
                sent.get(i).join();
                jdbc.sql("DELETE FROM outbox_events WHERE id = :id").param("id", event.id()).update();
            } catch (RuntimeException e) {
                failed = true;
                postpone(event, e);
            }
        }
        return !failed && events.size() == BATCH_SIZE;
    }

    /**
     * A topic that does not exist, or has no broker, makes Kafka wait and then throw at once. Only its own
     * events have to wait for it, and only the first one of a batch asks. An event that is too large is no
     * reason to hold back the others: they would come back together with it, every time.
     */
    private CompletableFuture<?> send(Event event, Set<String> unreachable) {
        if (unreachable.contains(event.topic())) {
            return CompletableFuture.failedFuture(new KafkaException(event.topic() + " cannot be reached"));
        }
        try {
            return trace.resume(event.traceParent(), "outbox send", () ->
                            kafka.send(event.topic(), event.messageKey().toString(), event.payload()))
                    .orTimeout(20, TimeUnit.SECONDS);
        } catch (KafkaException e) {
            if (!(e.getCause() instanceof RecordTooLargeException)) {
                unreachable.add(event.topic());
            }
            return CompletableFuture.failedFuture(e);
        }
    }

    /** Waits twice as long after every failure. Events are never given up; the gauge shows a backlog. */
    private void postpone(Event event, RuntimeException e) {
        long delay = Math.min(MAX_DELAY_SECONDS, 1L << Math.min(event.retryCount(), 10));
        log.warn("Event {} not sent (attempt {}), next try in {}s: {}",
                event.id(), event.retryCount() + 1, delay, e.getMessage());
        jdbc.sql("""
                        UPDATE outbox_events SET retry_count = retry_count + 1, last_error = :error,
                            next_attempt_at = now() + make_interval(secs => :delay) WHERE id = :id""")
                .param("error", String.valueOf(e.getMessage()))
                .param("delay", delay)
                .param("id", event.id())
                .update();
    }

    private long countPending() {
        return jdbc.sql("SELECT count(*) FROM outbox_events").query(Long.class).single();
    }

    private long ageOfOldest() {
        return jdbc.sql("SELECT coalesce(extract(epoch FROM now() - min(created_at)), 0)::bigint FROM outbox_events")
                .query(Long.class).single();
    }

    record Event(UUID id, String topic, UUID messageKey, String payload, int retryCount, String traceParent) {
    }
}
