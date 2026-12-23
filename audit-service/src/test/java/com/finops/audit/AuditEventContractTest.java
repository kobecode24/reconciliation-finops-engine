package com.finops.audit;

import au.com.dius.pact.consumer.MessagePactBuilder;
import au.com.dius.pact.consumer.dsl.PactDslJsonBody;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.consumer.junit5.ProviderType;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.annotations.Pact;
import au.com.dius.pact.core.model.messaging.Message;
import au.com.dius.pact.core.model.messaging.MessagePact;
import com.finops.audit.consumer.AuditEventConsumer.AuditEvent;
import com.finops.audit.domain.enums.AuditAction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.json.JsonMapper;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** Writes down what the audit log needs from the events of the worker. */
@ExtendWith(PactConsumerTestExt.class)
@PactTestFor(providerName = "reconciliation-worker", providerType = ProviderType.ASYNCH, pactVersion = PactSpecVersion.V3)
class AuditEventContractTest {

    private static final UUID ENTITY = UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7");

    @Pact(consumer = "audit-service")
    MessagePact auditEvent(MessagePactBuilder builder) {
        String actions = Arrays.stream(AuditAction.values()).map(Enum::name).collect(Collectors.joining("|"));
        PactDslJsonBody event = new PactDslJsonBody();
        event.uuid("eventId", ENTITY).stringType("tenantId", "acme").stringType("eventType", "RUN_COMPLETED")
                .stringType("entityType", "ReconciliationRun").uuid("entityId", ENTITY)
                .stringMatcher("action", actions, "STATUS_CHANGE").stringType("actor", "system")
                .stringMatcher("occurredAt", "\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:.+Z", "2026-03-31T08:00:00Z")
                .object("newState").stringType("status", "COMPLETED").closeObject();
        return builder.expectsToReceive("the event of a finished run").withContent(event).toPact();
    }

    @Test
    @PactTestFor(pactMethod = "auditEvent")
    void canBeStored(List<Message> messages) {
        AuditEvent event = new JsonMapper().readValue(messages.getFirst().contentsAsString(), AuditEvent.class);
        event.requireComplete();
        assertThat(event.entityId()).isEqualTo(ENTITY);
        assertThat(event.newState()).containsEntry("status", "COMPLETED");
    }
}
