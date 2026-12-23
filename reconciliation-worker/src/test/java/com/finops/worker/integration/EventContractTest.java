package com.finops.worker.integration;

import au.com.dius.pact.provider.PactVerifyProvider;
import au.com.dius.pact.provider.junit5.MessageTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import com.finops.worker.pdf.SampleStatement;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.awaitility.Awaitility.await;

/** Do the real events of the worker contain what the other services need? See contracts/README.md. */
@Provider("reconciliation-worker")
@PactFolder("../contracts")
class EventContractTest extends IntegrationTest {

    /** One real event of every topic and type, collected once. */
    private static final Map<String, String> EVENTS = new ConcurrentHashMap<>();

    @BeforeEach
    void target(PactVerificationContext context) throws Exception {
        context.setTarget(new MessageTestTarget(List.of("com.finops.worker.integration")));
        if (EVENTS.isEmpty()) {
            collect();
        }
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verify(PactVerificationContext context) {
        context.verifyInteraction();
    }

    private void collect() throws Exception {
        importFile(null, null, "matched.csv", "source_type,date,amount,currency\nBANK,2026-03-01,5,EUR\nERP,2026-03-01,5,EUR\n");
        importFile(null, null, "review.csv", "source_type,reference,date,amount,currency\nBANK,R100,2026-03-01,5,EUR\nERP,R100,2026-03-01,9,EUR\n");
        upload("maker", null, null, "broken.csv", "date,amount\n2026-03-01,abc\n");
        upload("maker", createAccount("Contract", "EUR"), "BANK", "doubtful.pdf",
                SampleStatement.print(SampleStatement.Layout.DE, 1, BigDecimal.ONE).pdf());
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(), ConsumerConfig.GROUP_ID_CONFIG, UUID.randomUUID().toString(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"), new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of("finops.audit.events", "finops.notification.events"));
            await().atMost(Duration.ofSeconds(40)).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(record -> {
                    if (record.value().contains(tenant)) {
                        EVENTS.put(record.topic() + "/" + json.readTree(record.value()).get("eventType").asString(), record.value());
                    }
                });
                return EVENTS.keySet().containsAll(List.of("finops.audit.events/RUN_COMPLETED", "finops.notification.events/RUN_COMPLETED",
                        "finops.notification.events/RUN_AWAITING_REVIEW", "finops.notification.events/BATCH_IMPORTED",
                        "finops.notification.events/BATCH_FAILED", "finops.notification.events/BATCH_NEEDS_REVIEW"));
            });
        }
    }

    @PactVerifyProvider("the event of a finished run")
    String finishedRun() {
        return EVENTS.get("finops.audit.events/RUN_COMPLETED");
    }

    @PactVerifyProvider("RUN_COMPLETED")
    String runCompleted() {
        return EVENTS.get("finops.notification.events/RUN_COMPLETED");
    }

    @PactVerifyProvider("RUN_AWAITING_REVIEW")
    String runAwaitingReview() {
        return EVENTS.get("finops.notification.events/RUN_AWAITING_REVIEW");
    }

    @PactVerifyProvider("BATCH_IMPORTED")
    String batchImported() {
        return EVENTS.get("finops.notification.events/BATCH_IMPORTED");
    }

    @PactVerifyProvider("BATCH_FAILED")
    String batchFailed() {
        return EVENTS.get("finops.notification.events/BATCH_FAILED");
    }

    @PactVerifyProvider("BATCH_NEEDS_REVIEW")
    String batchNeedsReview() {
        return EVENTS.get("finops.notification.events/BATCH_NEEDS_REVIEW");
    }
}
