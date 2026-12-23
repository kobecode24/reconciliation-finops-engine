package com.finops.worker.integration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OpenApiContractTest extends IntegrationTest {

    @Test
    @DisplayName("writes the description of the API, which the dashboard is compiled against")
    void describeApi() throws Exception {
        String api = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        JsonMapper pretty = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
        Path file = Files.createDirectories(Path.of("../contracts/openapi")).resolve("worker.json");
        Files.writeString(file, pretty.writeValueAsString(pretty.readTree(api)) + "\n");
    }
}
