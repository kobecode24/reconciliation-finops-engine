package com.finops.worker.integration;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The page "System" and the timeline: one organization must never see the numbers of another one. */
class SystemIntegrationTest extends IntegrationTest {

    /** A total over all organizations. If it ever reaches one of them, a test fails. */
    private static final String TOTAL = "8642";

    private static final String BOTH = """
            source_type,reference,date,amount,currency,counterparty
            BANK,INV-1001,2026-03-01,90.00,EUR,Secret Customer
            ERP,INV-1001,2026-03-01,100.00,EUR,Secret Customer
            BANK,B1,2026-03-01,500.00,EUR,Alpha
            """;

    private static final HttpServer PROMETHEUS = prometheus();

    /** Answers like Prometheus, with two copies of the gateway on two machines. It knows nothing about the seconds of the model. */
    private static HttpServer prometheus() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/", exchange -> {
                String question = URLDecoder.decode(String.valueOf(exchange.getRequestURI().getRawQuery()), StandardCharsets.UTF_8);
                String data;
                if (exchange.getRequestURI().getPath().endsWith("/alerts")) {
                    data = """
                            {"alerts":[{"labels":{"alertname":"KafkaConsumerLag","severity":"warning"},"state":"firing","activeAt":"2026-12-25T10:00:00.5Z",
                              "annotations":{"summary":"8642 messages behind","runbook_url":"https://example.com/runbook#kafkaconsumerlag"}},
                             {"labels":{"alertname":"Odd","severity":"info"},"state":"pending","activeAt":"2026-12-25T10:00:00Z",
                              "annotations":{"summary":"x","runbook_url":"javascript:alert(1)"}}]}""";
                } else if (question.contains("up{job=\"finops-services\"}")) {
                    data = result("""
                            {"metric":{"service":"api-gateway","pod":"gw-1","version":"abc"},"value":[1,"1"]},
                            {"metric":{"service":"api-gateway","pod":"gw-2","version":"abc"},"value":[1,"0"]},
                            {"metric":{"service":"reconciliation-api","pod":"api-1"},"value":[1,"1"]},
                            {"metric":{"service":"reconciliation-worker","pod":"w-1"},"value":[1,"1"]}""");
                } else if (question.contains("kube_pod_info")) {
                    data = result("""
                            {"metric":{"pod":"gw-1","container":"api-gateway","node":"machine-a","image_spec":"registry:5000/finops/api-gateway@sha256:0123456789abcdef"},"value":[1,"1"]},
                            {"metric":{"pod":"db-1","container":"postgres","node":"machine-a","image_spec":"registry:5000/postgresql:17.12"},"value":[1,"1"]},
                            {"metric":{"pod":"db-2","container":"postgres","node":"machine-b","image_spec":"registry:5000/postgresql:17.12"},"value":[1,"0"]},
                            {"metric":{"pod":"other","container":"opa","node":"machine-c","image_spec":"opa:1"},"value":[1,"1"]}""");
                } else if (question.contains("finops_ai_answer_seconds")) {
                    data = result("""
                            {"metric":{},"value":[1,"NaN"]}""");
                } else if (question.contains("kafka_consumer") && !question.contains("dlq")) {
                    data = result("{\"metric\":{},\"value\":[1,\"" + TOTAL + "\"]}");
                } else {
                    data = result("");
                }
                byte[] answer = ("{\"status\":\"success\",\"data\":" + data + "}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, answer.length);
                try (var body = exchange.getResponseBody()) {
                    body.write(answer);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String result(String samples) {
        return "{\"resultType\":\"vector\",\"result\":[" + samples + "]}";
    }

    @DynamicPropertySource
    static void monitoring(DynamicPropertyRegistry registry) {
        registry.add("system.prometheus", () -> "http://localhost:" + PROMETHEUS.getAddress().getPort());
        registry.add("system.grafana", () -> "https://grafana.example.com");
    }

    private ResultActions asOperator(String path) throws Exception {
        return mvc.perform(get("/api/v1" + path).with(jwt().jwt(token -> token.subject("operator"))
                .authorities(new SimpleGrantedAuthority("ROLE_OPERATOR"))));
    }

    private static double number(JsonNode system, String step, String field) {
        for (JsonNode candidate : system.get("path")) {
            if (candidate.get("step").asString().equals(step)) {
                assertThat(candidate.get(field).get("state").asString()).as(step + " " + field).isEqualTo("MEASURED");
                assertThat(candidate.get(field).get("measuredAt").isNull()).isFalse();
                return candidate.get(field).get("value").asDouble();
            }
        }
        throw new AssertionError(step);
    }

    @Test
    @DisplayName("an organization sees its own numbers, the other one sees none of them")
    void twoOrganizations() throws Exception {
        String first = tenant;
        UUID run = runOfSingleFile(BOTH);
        waitForRun(run, "AWAITING_REVIEW");

        JsonNode mine = read(fetch("maker", "/system"));
        assertThat(number(mine, "STORAGE", "total")).isEqualTo(1);
        assertThat(number(mine, "IMPORT", "lastDay")).isEqualTo(1);
        assertThat(number(mine, "REVIEW", "waiting")).isEqualTo(1);
        assertThat(number(mine, "MATCHING", "running")).isZero();

        tenant = "t-" + UUID.randomUUID();
        String answer = fetch("maker", "/system").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode theirs = json.readTree(answer);
        for (String step : List.of("STORAGE", "IMPORT", "REVIEW")) {
            assertThat(number(theirs, step, step.equals("STORAGE") ? "total" : step.equals("IMPORT") ? "lastDay" : "waiting")).as(step).isZero();
        }
        assertThat(answer).doesNotContain(first);

        // The same answer as for a run that does not exist
        String hidden = fetch("checker", "/runs/{id}/timeline", run).andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String unknown = fetch("checker", "/runs/{id}/timeline", UUID.randomUUID()).andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(hidden).get("detail")).isEqualTo(json.readTree(unknown).get("detail"));
        tenant = first;
    }

    @Test
    @DisplayName("totals, copies and machines are never in the answer for an organization")
    void noTotals() throws Exception {
        for (String role : List.of("maker", "analyst", "checker", "auditor", "admin")) {
            String answer = fetch(role, "/system").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(answer).doesNotContain(TOTAL, "gw-1", "db-1", "machine-a", "copies", "KafkaConsumerLag");
            fetch(role, "/platform").andExpect(status().isForbidden());
        }
        JsonNode services = read(fetch("maker", "/system")).get("services");
        assertThat(services).anySatisfy(service -> {
            assertThat(service.get("name").asString()).isEqualTo("GATEWAY");
            assertThat(service.get("health").asString()).isEqualTo("HEALTHY");
        });
        mvc.perform(get("/api/v1/platform")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("the operator sees totals and copies, but nothing of an organization")
    void operator() throws Exception {
        UUID run = runOfSingleFile(BOTH);
        waitForRun(run, "AWAITING_REVIEW");

        String text = asOperator("/platform").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(text).doesNotContain(tenant, "Secret", "javascript:");
        JsonNode platform = json.readTree(text);
        Map<String, JsonNode> figures = new HashMap<>();
        platform.get("figures").forEach(figure -> figures.put(figure.get("key").asString(), figure.get("value")));
        assertThat(figures.get("KAFKA_DELAY").get("value").asDouble()).isEqualTo(Double.parseDouble(TOTAL));
        assertThat(figures.get("SECONDS_PER_ANSWER").get("state").asString()).as("nothing was asked").isEqualTo("NOT_MEASURED");
        assertThat(figures.get("SECONDS_PER_ANSWER").get("value").isNull()).as("not zero").isTrue();
        assertThat(figures.get("DATABASE_COPIES").get("value").isNull()).as("nobody counts them").isTrue();

        JsonNode gateway = platform.get("services").get(0);
        assertThat(gateway.get("copies")).hasSize(2);
        assertThat(gateway.get("copies").get(0).get("machine").asString()).isEqualTo("machine-a");
        assertThat(gateway.get("copies").get(1).get("health").asString()).isEqualTo("UNHEALTHY");
        assertThat(gateway.get("copies").get(0).get("version").asString()).as("the start of the sum").isEqualTo("0123456789ab");
        Map<String, JsonNode> services = new HashMap<>();
        platform.get("services").forEach(service -> services.put(service.get("name").asString(), service));
        assertThat(services.get("API").get("copies")).as("not counted as a worker").hasSize(1);
        assertThat(services.get("WORKER").get("copies")).hasSize(1);
        JsonNode database = services.get("DATABASE").get("copies");
        assertThat(database).hasSize(2);
        assertThat(database.get(1).get("machine").asString()).isEqualTo("machine-b");
        assertThat(database.get(1).get("version").asString()).isEqualTo("17.12");
        assertThat(database.get(1).get("health").asString()).as("not ready").isEqualTo("UNHEALTHY");
        assertThat(services.get("KAFKA").get("copies")).as("nobody counts them").isEmpty();
        assertThat(text).doesNotContain("machine-c");
        assertThat(platform.get("alerts").get("list").get(0).get("runbook").asString()).startsWith("https://");
        assertThat(platform.get("alerts").get("list").get(1).get("runbook").isNull()).isTrue();
        assertThat(platform.get("links").get("temporal").isNull()).isTrue();

        for (String path : List.of("/system", "/runs", "/runs/" + run, "/runs/" + run + "/timeline", "/breaks", "/users")) {
            asOperator(path).andExpect(status().isForbidden());
        }
    }

    @Test
    @DisplayName("the timeline shows every step, and no text of the files")
    void timeline() throws Exception {
        UUID run = runOfSingleFile(BOTH);
        waitForRun(run, "AWAITING_REVIEW");
        for (JsonNode match : read(fetch("checker", "/review/pending?runId=" + run)).get("content")) {
            send("checker", "/review/{id}/approve", Map.of("note", "ok"), uuid(match.get("id"))).andExpect(status().isOk());
        }
        waitForRun(run, "COMPLETED");
        send("checker", "/runs/{id}/sign-off", Map.of("note", ""), run).andExpect(status().isOk());

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            String text = fetch("maker", "/runs/{id}/timeline", run).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(text).doesNotContain("Secret", "INV-1001", "90.00", tenant);
            JsonNode timeline = json.readTree(text);
            assertThat(timeline.get("state").asString()).isEqualTo("MEASURED");
            assertThat(timeline.get("steps")).extracting(step -> step.get("kind").asString())
                    .containsExactly("IMPORT", "MATCHING", "AI", "REVIEW", "COMPLETION", "SIGN_OFF");
            assertThat(timeline.get("steps")).allSatisfy(step -> {
                assertThat(step.get("progress").asString()).isEqualTo("DONE");
                assertThat(step.get("finishedAt").isNull()).isFalse();
            });
            assertThat(timeline.get("steps").get(1).get("attempts").asInt()).isEqualTo(1);
            assertThat(timeline.get("ai").get("questions").get("value").asDouble()).isZero();
        });
    }
}
