package com.finops.worker.integration;

import com.finops.common.tenant.TenantContext;
import com.finops.worker.ai.MatchAssistant;
import com.finops.worker.storage.ObjectStorage;
import io.opentelemetry.api.OpenTelemetry;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.opentelemetry.OpenTelemetryWorker;
import io.temporal.testing.TestEnvironmentOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.WorkerFactoryOptions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.MinIOContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The worker with real PostgreSQL, Kafka and object storage, and the test server of Temporal. The
 * worker connects as {@code finops_app}, as in production. Every test has its own tenant.
 */
@SpringBootTest(properties = {
        "management.tracing.export.enabled=false",
        "outbox.relay.interval=50", "stats.max-age=0s",
        "spring.ai-datasource.hikari.username=finops_ai_agent", "spring.ai-datasource.hikari.password=ai",
        "fx.url=http://localhost:1"}) // tests must not depend on a website
@AutoConfigureMockMvc
abstract class IntegrationTest {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17-trixie").asCompatibleSubstituteFor("postgres"))
            .withInitScript("create-app-role.sql");
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");
    static final MinIOContainer MINIO = new MinIOContainer(DockerImageName.parse(
                    new ImageFromDockerfile("finops/minio:test", false)
                            .withFileFromPath(".", Path.of("../docker/minio")).get())
            .asCompatibleSubstituteFor("minio/minio"));

    static {
        // Shared by all test classes; Ryuk removes them at the end
        Startables.deepStart(POSTGRES, KAFKA, MINIO).join();
        try (S3Client s3 = S3Client.builder().endpointOverride(URI.create(MINIO.getS3URL())).region(Region.US_EAST_1)
                .forcePathStyle(true).credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(MINIO.getUserName(), MINIO.getPassword()))).build()) {
            s3.createBucket(request -> request.bucket("finops-batches"));
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        // OutageIntegrationTest puts a proxy in between
        registry.add("spring.datasource.url", () -> "jdbc:postgresql://${test.database:%s:%d}/%s".formatted(
                POSTGRES.getHost(), POSTGRES.getMappedPort(5432), POSTGRES.getDatabaseName()));
        registry.add("spring.liquibase.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "finops_app");
        registry.add("spring.datasource.password", () -> "app");
        registry.add("spring.liquibase.user", POSTGRES::getUsername);
        registry.add("spring.liquibase.password", POSTGRES::getPassword);
        registry.add("spring.ai-datasource.hikari.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("minio.endpoint", () -> "${test.storage:" + MINIO.getS3URL() + "}");
        registry.add("minio.access-key", MINIO::getUserName);
        registry.add("minio.secret-key", MINIO::getPassword);
    }

    @TestConfiguration
    static class Temporal {
        @Bean(destroyMethod = "close")
        TestWorkflowEnvironment temporalServer(OpenTelemetry openTelemetry) {
            WorkflowClientOptions.Builder client = WorkflowClientOptions.newBuilder();
            OpenTelemetryWorker.configureTracing(client, WorkerFactoryOptions.newBuilder(), openTelemetry);
            return TestWorkflowEnvironment.newInstance(TestEnvironmentOptions.newBuilder()
                    .setUseTimeskipping(false).setWorkflowClientOptions(client.build()).build());
        }

        @Bean
        @Primary
        WorkflowClient testWorkflowClient(TestWorkflowEnvironment server) {
            return server.getWorkflowClient();
        }
    }

    @Autowired MockMvc mvc;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectStorage storage;
    /** Answers "no suggestion" unless a test says otherwise. */
    @MockitoBean MatchAssistant assistant;

    String tenant;

    @BeforeEach
    void newTenant() {
        tenant = "t-" + UUID.randomUUID();
    }

    /** Triggers keep the totals of the runs. Whatever a test did, they must be what adding everything up gives. */
    @AfterEach
    void totalsAreRight() {
        assertThat(inTenant(() -> jdbc.queryForList("""
                SELECT r.id, n.matched, n.discrepancies, n.pending, c.*
                FROM reconciliation_runs r LEFT JOIN run_totals n ON n.run_id = r.id
                LEFT JOIN LATERAL (
                    SELECT count(m.transaction_id) FILTER (WHERE g.status IN ('CONFIRMED', 'UNMATCH_PROPOSED') AND NOT g.discrepancy) AS real_matched,
                           count(DISTINCT g.id) FILTER (WHERE g.discrepancy AND g.status IN ('PROPOSED', 'CONFIRMED', 'UNMATCH_PROPOSED')) AS real_discrepancies,
                           count(DISTINCT g.id) FILTER (WHERE g.status IN ('PROPOSED', 'UNMATCH_PROPOSED')) AS real_pending
                    FROM match_groups g JOIN match_group_members m ON m.group_id = g.id WHERE g.run_id = r.id) c ON true
                WHERE (coalesce(n.matched, 0), coalesce(n.discrepancies, 0), coalesce(n.pending, 0))
                      IS DISTINCT FROM (real_matched, real_discrepancies, real_pending)"""))).isEmpty();
    }

    // ── API ───────────────────────────────────────────────────────────

    /** Users are named after their role; "maker-2" is another person with the same role. */
    MockHttpServletRequestBuilder as(String user, MockHttpServletRequestBuilder request) {
        return request.with(jwt()
                .jwt(token -> token.subject(user).claim("organization", List.of(tenant))
                        .claim("name", "Name of " + user).claim("email", user + "@example.com"))
                .authorities(new SimpleGrantedAuthority("ROLE_" + user.split("-")[0].toUpperCase())));
    }

    ResultActions fetch(String user, String path, Object... args) throws Exception {
        return mvc.perform(as(user, get("/api/v1" + path, args)));
    }

    ResultActions send(String user, String path, Object body, Object... args) throws Exception {
        return mvc.perform(as(user, post("/api/v1" + path, args)).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)));
    }

    JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andExpect(status().is2xxSuccessful()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
    }

    // ── Steps ─────────────────────────────────────────────────────────

    UUID createAccount(String name, String currency) throws Exception {
        return uuid(read(send("maker", "/accounts", Map.of("name", name, "currency", currency))).get("id"));
    }

    /** Does what the gateway does after an upload. */
    UUID upload(String uploader, UUID account, String side, String fileName, String content, String... balances) {
        return upload(uploader, account, side, fileName, content.getBytes(StandardCharsets.UTF_8), balances);
    }

    UUID upload(String uploader, UUID account, String side, String fileName, byte[] content, String... balances) {
        UUID batch = UUID.randomUUID();
        String key = "tenants/" + tenant + "/" + batch + "/" + fileName;
        storage.put(key, content);
        Map<String, Object> event = new HashMap<>(Map.of("batchId", batch, "tenantId", tenant, "fileName", fileName,
                "fileType", "CSV", "fileSizeBytes", content.length, "objectKey", key, "uploadedBy", uploader));
        event.put("accountId", account);
        event.put("side", side);
        if (balances.length == 2) {
            event.put("openingBalance", balances[0]);
            event.put("closingBalance", balances[1]);
        }
        kafka.send("finops.batch.ingestion", batch.toString(), json.writeValueAsString(event));
        return batch;
    }

    JsonNode waitForBatch(UUID batch, String expected) {
        return waitFor("/batches/" + batch, "status", expected);
    }

    JsonNode waitForRun(UUID run, String expected) {
        return waitFor("/runs/" + run, "status", expected);
    }

    private JsonNode waitFor(String path, String field, String expected) {
        JsonNode[] last = new JsonNode[1];
        await().alias(path + " " + expected).atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100)).until(() -> {
            var response = fetch("checker", path).andReturn().getResponse();
            if (response.getStatus() != 200) {
                return false;
            }
            last[0] = json.readTree(response.getContentAsString());
            String value = last[0].get(field).asString();
            if (!value.equals(expected) && value.equals("FAILED")) {
                throw new AssertionError("Failed: " + last[0].get("errorMessage"));
            }
            return value.equals(expected);
        });
        return last[0];
    }

    UUID importFile(UUID account, String side, String fileName, String content) {
        UUID batch = upload("maker", account, side, fileName, content);
        waitForBatch(batch, "IMPORTED");
        return batch;
    }

    UUID startRun(UUID account, String from, String to) throws Exception {
        return uuid(read(send("maker", "/runs", Map.of("accountId", account, "from", from, "to", to))).get("id"));
    }

    UUID runOfSingleFile(String content) {
        UUID batch = importFile(null, null, "both.csv", content);
        UUID[] run = new UUID[1];
        await().atMost(Duration.ofSeconds(20)).until(() -> {
            for (JsonNode candidate : read(fetch("checker", "/runs")).get("content")) {
                if (batch.toString().equals(candidate.get("batchId").asString())) {
                    run[0] = uuid(candidate.get("id"));
                }
            }
            return run[0] != null;
        });
        return run[0];
    }

    JsonNode matches(UUID run) throws Exception {
        return read(fetch("checker", "/runs/{id}/matches", run)).get("content");
    }

    JsonNode breaks(String query) throws Exception {
        return read(fetch("checker", "/breaks" + query)).get("content");
    }

    <T> T inTenant(java.util.concurrent.Callable<T> work) {
        return TenantContext.call(tenant, work);
    }

    static UUID uuid(JsonNode node) {
        return UUID.fromString(node.asString());
    }
}
