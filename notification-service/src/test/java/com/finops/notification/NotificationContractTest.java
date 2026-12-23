package com.finops.notification;

import au.com.dius.pact.consumer.MessagePactBuilder;
import au.com.dius.pact.consumer.dsl.PactDslJsonBody;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.consumer.junit5.ProviderType;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.annotations.Pact;
import au.com.dius.pact.core.model.messaging.Message;
import au.com.dius.pact.core.model.messaging.MessagePact;
import com.finops.notification.event.NotificationEvent;
import com.finops.notification.event.NotificationMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Writes down what the notifications need from the events of the worker: every value in their text. */
@ExtendWith(PactConsumerTestExt.class)
@PactTestFor(providerName = "reconciliation-worker", providerType = ProviderType.ASYNCH, pactVersion = PactSpecVersion.V3)
class NotificationContractTest {

    private static final UUID ID = UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7");

    @Pact(consumer = "notification-service")
    MessagePact runCompleted(MessagePactBuilder builder) {
        return pact(builder, "RUN_COMPLETED", details -> details.stringType("name", "Main March")
                .integerType("matched", 90).integerType("discrepancies", 1).integerType("open", 9));
    }

    @Pact(consumer = "notification-service")
    MessagePact runAwaitingReview(MessagePactBuilder builder) {
        return pact(builder, "RUN_AWAITING_REVIEW", details -> details.stringType("name", "Main March").integerType("proposals", 3));
    }

    @Pact(consumer = "notification-service")
    MessagePact batchImported(MessagePactBuilder builder) {
        return pact(builder, "BATCH_IMPORTED", details -> details.stringType("fileName", "bank.sta").integerType("totalRecords", 21));
    }

    @Pact(consumer = "notification-service")
    MessagePact batchFailed(MessagePactBuilder builder) {
        return pact(builder, "BATCH_FAILED", details -> details.stringType("fileName", "bank.sta").stringType("error", "Line 3"));
    }

    @Pact(consumer = "notification-service")
    MessagePact batchNeedsReview(MessagePactBuilder builder) {
        return pact(builder, "BATCH_NEEDS_REVIEW", details -> details.stringType("fileName", "scan.pdf"));
    }

    @Test
    @PactTestFor(pactMethod = "runCompleted")
    void runCompletedIsReadable(List<Message> messages) {
        assertReadable(messages, "Main March: 90 matched, 1 discrepancies, 9 open");
    }

    @Test
    @PactTestFor(pactMethod = "runAwaitingReview")
    void runAwaitingReviewIsReadable(List<Message> messages) {
        assertReadable(messages, "Main March: 3 proposals wait for a decision");
    }

    @Test
    @PactTestFor(pactMethod = "batchImported")
    void batchImportedIsReadable(List<Message> messages) {
        assertReadable(messages, "bank.sta: 21 records");
    }

    @Test
    @PactTestFor(pactMethod = "batchFailed")
    void batchFailedIsReadable(List<Message> messages) {
        assertReadable(messages, "bank.sta: Line 3");
    }

    @Test
    @PactTestFor(pactMethod = "batchNeedsReview")
    void batchNeedsReviewIsReadable(List<Message> messages) {
        assertReadable(messages, "scan.pdf was read from a PDF. Please check the marked rows.");
    }

    private static MessagePact pact(MessagePactBuilder builder, String type, java.util.function.Consumer<PactDslJsonBody> details) {
        PactDslJsonBody event = new PactDslJsonBody();
        event.uuid("eventId", ID).stringType("tenantId", "acme").stringValue("eventType", type).uuid("entityId", ID);
        PactDslJsonBody state = event.object("newState");
        details.accept(state);
        state.closeObject();
        return builder.expectsToReceive(type).withContent(event).toPact();
    }

    private static void assertReadable(List<Message> messages, String text) {
        NotificationEvent event = new JsonMapper().readValue(messages.getFirst().contentsAsString(), NotificationEvent.class);
        assertThat(NotificationMessage.of(event).message()).isEqualTo(text);
    }
}
