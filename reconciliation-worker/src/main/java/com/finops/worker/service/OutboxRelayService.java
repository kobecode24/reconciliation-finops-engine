package com.finops.worker.service;

import com.finops.worker.domain.entity.OutboxEvent;
import com.finops.worker.domain.enums.OutboxStatus;
import com.finops.worker.domain.repository.OutboxRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Outbox Relay — three-phase polling pattern for durable Kafka event delivery.
 *
 * <p><strong>Change 19 — Three-Phase Decoupling:</strong>
 * <ol>
 *   <li><strong>Phase 1 (µTX):</strong> CTE-based claim with {@code FOR UPDATE SKIP LOCKED}.
 *       The CTE materializes the lock set, bypassing PostgreSQL's nested loop planner bug
 *       where {@code LIMIT} could be executed inside a nested loop, locking thousands of rows.</li>
 *   <li><strong>Phase 2 (no TX):</strong> Kafka publish outside any transaction boundary.
 *       If Kafka is slow (network latency, broker restart), no DB connection is held.</li>
 *   <li><strong>Phase 3 (µTX):</strong> Physical DELETE of successfully published events.
 *       Prevents table bloat and statistics skewing that causes the PostgreSQL query planner
 *       to switch from Index Scan to catastrophic Sequential Scan on large tables.</li>
 * </ol>
 *
 * <p><strong>Performance design:</strong>
 * <ul>
 *   <li>Partial index (WHERE status='PENDING') keeps index at few KB</li>
 *   <li>SKIP LOCKED enables zero-contention parallel polling across instances</li>
 *   <li>Physical DELETE keeps operational table infinitesimally small</li>
 *   <li>Scheduled polling with configurable interval</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OutboxRelayService {

    private static final int BATCH_SIZE = 100;

    private final OutboxRepository outboxRepository;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final TransactionTemplate transactionTemplate;

    /**
     * Three-phase outbox relay — claim, publish, delete.
     *
     * <p>DB connections are held for milliseconds (claim + delete), not for
     * the duration of Kafka network I/O. This prevents connection pool
     * exhaustion when Kafka brokers are slow or restarting.
     */
    @Scheduled(fixedDelayString = "${outbox.relay.interval:500}")
    public void pollAndPublish() {
        // ── Change 31: Non-transactional probe for idle state ────────────
        // Prevents connection leak during idle periods. Simple COUNT uses
        // auto-commit connection released in <1ms, never entering TransactionTemplate.
        // Log showed 15-minute leak when housekeeper was CPU-starved.
        long pending = outboxRepository.countByStatus(OutboxStatus.PENDING);
        if (pending == 0) {
            return;
        }

        // ── Phase 1 (µTX): CTE-based claim with bounded LIMIT ──────────
        // Uses FOR UPDATE SKIP LOCKED inside a CTE to materialize the lock set,
        // preventing the nested loop planner bug from locking unbounded rows.
        List<OutboxEvent> claimed = transactionTemplate.execute(status ->
                outboxRepository.claimPendingBatch(BATCH_SIZE)
        );

        if (claimed == null || claimed.isEmpty()) {
            return;
        }

        log.debug("Outbox relay: claimed {} events", claimed.size());

        // ── Phase 2 (no TX): Publish to Kafka outside transaction ───────
        // No DB connection held during Kafka I/O.
        List<UUID> successfulIds = new ArrayList<>();
        List<OutboxEvent> failedEvents = new ArrayList<>();

        for (OutboxEvent event : claimed) {
            try {
                // Add the envelope fields consumers read: 'type' (notification-service) and
                // eventType/entityType/entityId (audit-service)
                Map<String, Object> enrichedPayload = new HashMap<>(event.getPayload());
                enrichedPayload.put("type", event.getEventType());
                enrichedPayload.put("eventType", event.getEventType());
                enrichedPayload.put("entityType", event.getAggregateType());
                enrichedPayload.put("entityId", event.getAggregateId().toString());

                // ── Change 28: Synchronous Kafka ACK ───────────────────────
                // kafkaTemplate.send() returns CompletableFuture. Without .get(),
                // events are physical-DELETEd in Phase 3 before Kafka confirms
                // receipt — DATA LOSS if broker is down. .get(10s) blocks until
                // broker acknowledges, catching delivery failures.
                List<String> topics = resolveTopicsForEvent(event);
                for (String topic : topics) {
                    kafkaTemplate.send(topic, event.getAggregateId().toString(), enrichedPayload)
                            .get(10, TimeUnit.SECONDS);
                }

                successfulIds.add(event.getId());
                log.debug("Outbox event published: id={}, topics={}, type={}",
                        event.getId(), topics, event.getEventType());

            } catch (Exception e) {
                event.setRetryCount(event.getRetryCount() + 1);
                event.setLastError(e.getMessage());

                if (event.getRetryCount() >= 5) {
                    event.setStatus(OutboxStatus.FAILED);
                    log.error("Outbox event permanently failed after {} retries: id={}, type={}",
                            event.getRetryCount(), event.getId(), event.getEventType(), e);
                } else {
                    // Reset to PENDING for next poll cycle
                    event.setStatus(OutboxStatus.PENDING);
                    log.warn("Outbox event retry {}/{}: id={}, error={}",
                            event.getRetryCount(), 5, event.getId(), e.getMessage());
                }
                failedEvents.add(event);
            }
        }

        // ── Phase 3 (µTX): Archive → Physical DELETE successful + save failures ───
        // Change 38: Archive to outbox_archive before DELETE for audit trail.
        // Keeps the operational outbox table infinitesimally small (only pending rows).
        // Prevents statistics skewing → PostgreSQL always uses the partial index.
        transactionTemplate.executeWithoutResult(status -> {
            if (!successfulIds.isEmpty()) {
                outboxRepository.archiveByIds(successfulIds);
                outboxRepository.physicalDeleteByIds(successfulIds);
                log.debug("Archived and deleted {} published outbox events", successfulIds.size());
            }
            if (!failedEvents.isEmpty()) {
                outboxRepository.saveAll(failedEvents);
            }
        });
    }

    /**
     * Maps event type to Kafka topic(s).
     * BATCH_* events go to BOTH audit and notification topics: they must be audited, and
     * the NotificationEventConsumer pushes them as WebSocket updates. If one send fails the
     * whole event is retried, so a consumer can see it twice (at-least-once delivery).
     */
    private List<String> resolveTopicsForEvent(OutboxEvent event) {
        return switch (event.getEventType()) {
            case String s when s.startsWith("BATCH_") -> List.of("finops.audit.events", "finops.notification.events");
            case String s when s.startsWith("NOTIFICATION_") -> List.of("finops.notification.events");
            default -> List.of("finops.audit.events");
        };
    }
}

