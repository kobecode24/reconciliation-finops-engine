package com.finops.worker.consumer;

import au.com.dius.pact.consumer.MessagePactBuilder;
import au.com.dius.pact.consumer.dsl.PactDslJsonBody;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.consumer.junit5.ProviderType;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.annotations.Pact;
import au.com.dius.pact.core.model.messaging.Message;
import au.com.dius.pact.core.model.messaging.MessagePact;
import com.finops.worker.consumer.BatchIngestionConsumer.ClaimCheckEvent;
import com.finops.worker.consumer.SyntheticFilesConsumer.GeneratedFiles;
import com.finops.worker.matching.Side;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Writes down what the worker needs from the gateway and from the test data service. */
@ExtendWith(PactConsumerTestExt.class)
class IncomingContractTest {

    private static final UUID ID = UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7");

    @Pact(consumer = "reconciliation-worker", provider = "api-gateway")
    MessagePact upload(MessagePactBuilder builder) {
        return builder.expectsToReceive("an uploaded file").withContent(new PactDslJsonBody()
                .uuid("batchId", ID).stringType("tenantId", "acme").stringType("fileName", "bank.csv").stringType("fileType", "CSV")
                .integerType("fileSizeBytes", 1024).stringType("objectKey", "tenants/acme/1/bank.csv").stringType("uploadedBy", "u1")
                .uuid("accountId", ID).stringMatcher("side", "BANK|ERP", "BANK")
                .decimalType("openingBalance", 100.5).decimalType("closingBalance", 90.25)).toPact();
    }

    @Pact(consumer = "reconciliation-worker", provider = "data-synthesis-service")
    MessagePact generatedFiles(MessagePactBuilder builder) {
        PactDslJsonBody event = new PactDslJsonBody();
        event.stringType("tenantId", "acme").stringType("accountName", "Demo CSV 42").stringMatcher("currency", "[A-Z]{3}", "EUR");
        event.eachLike("files").uuid("batchId", ID).stringMatcher("side", "BANK|ERP", "BANK").stringType("fileName", "bank.csv")
                .stringType("objectKey", "synthetic/acme/1/bank.csv").integerType("sizeBytes", 1024).closeObject().closeArray();
        return builder.expectsToReceive("generated files").withContent(event).toPact();
    }

    @Test
    @PactTestFor(pactMethod = "upload", providerType = ProviderType.ASYNCH, pactVersion = PactSpecVersion.V3)
    void uploadIsReadable(List<Message> messages) {
        ClaimCheckEvent event = new JsonMapper().readValue(messages.getFirst().contentsAsString(), ClaimCheckEvent.class);
        assertThat(event.batchId()).isEqualTo(ID);
        assertThat(event.side()).isEqualTo(Side.BANK);
        assertThat(event.closingBalance()).isEqualByComparingTo("90.25");
    }

    @Test
    @PactTestFor(pactMethod = "generatedFiles", providerType = ProviderType.ASYNCH, pactVersion = PactSpecVersion.V3)
    void generatedFilesAreReadable(List<Message> messages) {
        GeneratedFiles event = new JsonMapper().readValue(messages.getFirst().contentsAsString(), GeneratedFiles.class);
        assertThat(event.files()).singleElement().satisfies(file -> assertThat(file.sizeBytes()).isEqualTo(1024));
    }
}
