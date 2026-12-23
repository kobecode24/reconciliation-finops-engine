package com.finops.gateway;

import au.com.dius.pact.provider.PactVerifyProvider;
import au.com.dius.pact.provider.junit5.MessageTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import com.finops.gateway.config.KafkaProducerConfig;
import com.finops.gateway.dto.ClaimCheckEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Does the message of the gateway contain what the worker needs? See contracts/README.md. */
@Provider("api-gateway")
@PactFolder("../contracts")
class UploadContractTest {

    @BeforeEach
    void target(PactVerificationContext context) {
        context.setTarget(new MessageTestTarget(List.of("com.finops.gateway")));
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verify(PactVerificationContext context) {
        context.verifyInteraction();
    }

    @PactVerifyProvider("an uploaded file")
    String uploadedFile() {
        KafkaProducerConfig config = new KafkaProducerConfig();
        ReflectionTestUtils.setField(config, "bootstrapServers", "unused:9092");
        var event = new ClaimCheckEvent(UUID.randomUUID(), "acme", "bank.csv", "CSV", 1024, "tenants/acme/1/bank.csv", "u1",
                Instant.now(), UUID.randomUUID(), "BANK", new BigDecimal("100.5"), new BigDecimal("90.25"));
        // The same serializer as in production
        var serializer = config.producerFactory(new JsonMapper()).getValueSerializer();
        return new String(serializer.serialize("finops.batch.ingestion", event), StandardCharsets.UTF_8);
    }
}
