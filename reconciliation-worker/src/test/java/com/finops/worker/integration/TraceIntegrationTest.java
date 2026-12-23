package com.finops.worker.integration;

import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.TestPropertySource;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@AutoConfigureTracing
@TestPropertySource(properties = {"management.tracing.export.enabled=true", "management.tracing.export.otlp.enabled=false"})
class TraceIntegrationTest extends IntegrationTest {

    private static final Queue<SpanData> SPANS = new ConcurrentLinkedQueue<>();

    @TestConfiguration
    static class Spans {
        @Bean
        SimpleSpanProcessor spanProcessor() {
            return SimpleSpanProcessor.builder(new SpanExporter() {
                @Override
                public CompletableResultCode export(Collection<SpanData> spans) {
                    SPANS.addAll(spans);
                    return CompletableResultCode.ofSuccess();
                }

                @Override
                public CompletableResultCode flush() {
                    return CompletableResultCode.ofSuccess();
                }

                @Override
                public CompletableResultCode shutdown() {
                    return CompletableResultCode.ofSuccess();
                }
            }).build();
        }
    }

    @Autowired
    private MeterRegistry metrics;

    @Test
    @DisplayName("one trace: message of the gateway, workflow, activities, outbox and the event for the audit log")
    void oneTrace() throws Exception {
        String traceId = "0af7651916cd43dd8448eb211c80319c";
        double importedBefore = imported();
        UUID batch = UUID.randomUUID();
        byte[] content = "date,amount,counterparty\n2026-03-01,5.00,Acme\n".getBytes(StandardCharsets.UTF_8);
        String key = "tenants/" + tenant + "/" + batch + "/bank.csv";
        storage.put(key, content);
        Map<String, Object> event = new HashMap<>(Map.of("batchId", batch, "tenantId", tenant, "fileName", "bank.csv",
                "fileType", "CSV", "fileSizeBytes", content.length, "objectKey", key, "uploadedBy", "maker",
                "accountId", createAccount("Trace", "EUR"), "side", "BANK"));
        ProducerRecord<String, String> message = new ProducerRecord<>("finops.batch.ingestion", batch.toString(), json.writeValueAsString(event));
        message.headers().add("traceparent", ("00-" + traceId + "-b7ad6b7169203331-01").getBytes(StandardCharsets.UTF_8));
        try (KafkaConsumer<String, String> audit = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(), ConsumerConfig.GROUP_ID_CONFIG, UUID.randomUUID().toString(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"), new StringDeserializer(), new StringDeserializer())) {
            audit.subscribe(List.of("finops.audit.events"));
            // Not over the KafkaTemplate, which would start a trace of its own
            try (var producer = kafka.getProducerFactory().createNonTransactionalProducer()) {
                producer.send(message).get();
            }
            waitForBatch(batch, "IMPORTED");

            ConsumerRecord<String, String>[] imported = new ConsumerRecord[1];
            await().atMost(Duration.ofSeconds(20)).until(() -> {
                audit.poll(Duration.ofMillis(200)).forEach(record -> {
                    if (record.value().contains(batch.toString()) && record.value().contains("BATCH_IMPORTED")) {
                        imported[0] = record;
                    }
                });
                return imported[0] != null;
            });
            assertThat(new String(imported[0].headers().lastHeader("traceparent").value(), StandardCharsets.UTF_8)).contains(traceId);
            assertThat(json.readTree(imported[0].value()).get("traceId").asString()).isEqualTo(traceId);
        }
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(SPANS).filteredOn(span -> span.getTraceId().equals(traceId))
                .extracting(SpanData::getName).contains("finops.batch.ingestion process", "StartWorkflow:ImportWorkflow",
                        "RunWorkflow:ImportWorkflow", "RunActivity:ImportImportFile", "outbox send", "finops.audit.events send"));
        assertThat(imported()).isEqualTo(importedBefore + 1);
    }

    private double imported() {
        return metrics.counter("finops.transactions.imported", "side", "BANK").count();
    }
}
