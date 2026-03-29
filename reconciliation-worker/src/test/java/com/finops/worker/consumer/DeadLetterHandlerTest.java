package com.finops.worker.consumer;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link DeadLetterHandler} — DLT message processing.
 *
 * <p>Validates the four responsibilities of the dead letter handler:
 * <ol>
 *   <li>Enrichment — add failure context to the event</li>
 *   <li>Logging — structured alertable log output</li>
 *   <li>Storage — persist to dead_letter_events table via JdbcTemplate</li>
 *   <li>Metrics — emit Micrometer counter for Prometheus/Grafana alerting</li>
 * </ol>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("DeadLetterHandler — Dead Letter Topic Processing")
class DeadLetterHandlerTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Mock
    private MeterRegistry meterRegistry;

    @Mock
    private ObjectMapper objectMapper;

    @Mock
    private Counter counter;

    @InjectMocks
    private DeadLetterHandler deadLetterHandler;

    @BeforeEach
    void setUp() {
        // Counter.builder returns a mock counter
        when(meterRegistry.counter(anyString(), any(String[].class))).thenReturn(counter);
    }

    @Test
    @DisplayName("DLT message → persisted to dead_letter_events table with batchId")
    void persistsToDeadLetterTable() throws Exception {
        Map<String, Object> event = Map.of("batchId", "batch-123", "fileName", "test.csv");
        when(objectMapper.writeValueAsString(event)).thenReturn("{\"batchId\":\"batch-123\"}");

        deadLetterHandler.handleDeadLetter(
                event,
                "finops.batch.ingestion-dlt",
                "Processing failed: timeout",
                "finops.batch.ingestion"
        );

        // Verify INSERT into dead_letter_events
        verify(jdbcTemplate).update(
                contains("INSERT INTO dead_letter_events"),
                eq("batch-123"),                    // batch_id
                eq("finops.batch.ingestion"),        // original_topic
                eq("finops.batch.ingestion-dlt"),     // dlt_topic
                eq("Processing failed: timeout"),     // error_message
                eq("{\"batchId\":\"batch-123\"}")      // payload (jsonb)
        );
    }

    @Test
    @DisplayName("DLT message → Micrometer counter incremented with original topic tag")
    void emitsMicrometerCounter() throws Exception {
        Map<String, Object> event = Map.of("batchId", "batch-456");
        when(objectMapper.writeValueAsString(event)).thenReturn("{}");

        deadLetterHandler.handleDeadLetter(
                event,
                "finops.batch.ingestion-dlt",
                "Deserialization error",
                "finops.batch.ingestion"
        );

        // Verify counter emitted with correct tag
        verify(meterRegistry).counter("finops.dlq.received.total",
                "topic", "finops.batch.ingestion");
        verify(counter).increment();
    }

    @Test
    @DisplayName("Missing batchId in event → uses 'UNKNOWN' as batchId")
    void missingBatchIdFallback() throws Exception {
        Map<String, Object> event = Map.of("someOtherKey", "value");
        when(objectMapper.writeValueAsString(event)).thenReturn("{}");

        deadLetterHandler.handleDeadLetter(
                event,
                "finops.batch.ingestion-dlt",
                "Some error",
                null // null original topic
        );

        // Verify INSERT uses "UNKNOWN" for batch_id and "unknown" for null originalTopic
        verify(jdbcTemplate).update(
                contains("INSERT INTO dead_letter_events"),
                eq("UNKNOWN"),    // batch_id fallback
                eq("unknown"),    // originalTopic null fallback
                anyString(),
                anyString(),
                anyString()
        );
    }
}
