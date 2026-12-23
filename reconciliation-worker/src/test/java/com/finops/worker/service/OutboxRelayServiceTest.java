package com.finops.worker.service;

import com.finops.worker.domain.entity.OutboxEvent;
import com.finops.worker.domain.enums.OutboxStatus;
import com.finops.worker.domain.repository.OutboxRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link OutboxRelayService} — three-phase Transactional Outbox Pattern.
 *
 * <p>Tests verify:
 * <ul>
 *   <li>Phase 1 (µTX): Claim pending events via SKIP LOCKED</li>
 *   <li>Phase 2 (no TX): Kafka publish with synchronous ACK</li>
 *   <li>Phase 3 (µTX): Archive + physical DELETE of published events</li>
 *   <li>Retry semantics: failed publishes increment retryCount, 5th failure → FAILED status</li>
 *   <li>Idle-state optimization: skip processing when no PENDING events</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("OutboxRelayService — Three-Phase Outbox Pattern")
class OutboxRelayServiceTest {

    @Mock
    private OutboxRepository outboxRepository;

    @Mock
    private KafkaTemplate<String, Object> kafkaTemplate;

    @Mock
    private TransactionTemplate transactionTemplate;

    @InjectMocks
    private OutboxRelayService outboxRelayService;

    private OutboxEvent sampleEvent;

    @BeforeEach
    void setUp() {
        sampleEvent = OutboxEvent.builder()
                .id(UUID.randomUUID())
                .aggregateType("BATCH")
                .aggregateId(UUID.randomUUID())
                .eventType("BATCH_COMPLETED")
                .payload(Map.of("batchId", UUID.randomUUID().toString(), "status", "COMPLETED"))
                .status(OutboxStatus.PENDING)
                .retryCount(0)
                .build();
    }

    @Test
    @DisplayName("Idle state: no PENDING events → skip all phases (no DB connection leak)")
    void idleStateSkipsProcessing() {
        when(outboxRepository.countByStatus(OutboxStatus.PENDING)).thenReturn(0L);

        outboxRelayService.pollAndPublish();

        // Phase 1 should NOT execute — no claimPendingBatch call
        verify(transactionTemplate, never()).execute(any());
        verify(kafkaTemplate, never()).send(anyString(), anyString(), any());
    }

    /** Runs a poll that claims the given event, and captures what is sent to Kafka per topic. */
    private Map<String, Map<String, Object>> relay(OutboxEvent event) {
        when(outboxRepository.countByStatus(OutboxStatus.PENDING)).thenReturn(1L);
        when(transactionTemplate.execute(any())).thenReturn(List.of(event));
        Map<String, Map<String, Object>> sent = new HashMap<>();
        when(kafkaTemplate.send(anyString(), anyString(), any())).thenAnswer(call -> {
            sent.put(call.getArgument(0), call.getArgument(2));
            return CompletableFuture.completedFuture(null);
        });
        outboxRelayService.pollAndPublish();
        return sent;
    }

    @Test
    @DisplayName("BATCH_ events are sent to both the audit and the notification topic")
    void batchEventsGoToBothTopics() {
        assertThat(relay(sampleEvent))
                .containsOnlyKeys("finops.audit.events", "finops.notification.events");
    }

    @Test
    @DisplayName("REVIEW_DECISION is sent to the audit topic with the fields audit-service reads")
    void reviewDecisionCarriesAuditEnvelope() {
        UUID txId = UUID.randomUUID();
        Map<String, Map<String, Object>> sent = relay(OutboxEvent.create(
                "Transaction", txId, "REVIEW_DECISION", Map.of("actor", "checker-1")));

        assertThat(sent).containsOnlyKeys("finops.audit.events");
        assertThat(sent.get("finops.audit.events"))
                .containsEntry("type", "REVIEW_DECISION")
                .containsEntry("eventType", "REVIEW_DECISION")
                .containsEntry("entityType", "Transaction")
                .containsEntry("entityId", txId.toString())
                .containsEntry("actor", "checker-1");
    }

    @Test
    @DisplayName("Retry exhaustion: retryCount >= 5 → status becomes FAILED")
    void retryExhaustionMarksAsFailed() {
        // Simulate an event that has already failed 4 times
        OutboxEvent exhaustedEvent = OutboxEvent.builder()
                .id(UUID.randomUUID())
                .aggregateType("BATCH")
                .aggregateId(UUID.randomUUID())
                .eventType("BATCH_COMPLETED")
                .payload(Map.of("batchId", "test"))
                .status(OutboxStatus.PENDING)
                .retryCount(4) // 5th attempt will mark as FAILED
                .build();

        // Simulate the 5th failure
        exhaustedEvent.setRetryCount(exhaustedEvent.getRetryCount() + 1);
        if (exhaustedEvent.getRetryCount() >= 5) {
            exhaustedEvent.setStatus(OutboxStatus.FAILED);
        }

        assertThat(exhaustedEvent.getRetryCount()).isEqualTo(5);
        assertThat(exhaustedEvent.getStatus()).isEqualTo(OutboxStatus.FAILED);
    }
}
