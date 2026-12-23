package com.finops.audit;

import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.SerializationFeature;
import java.nio.file.Files;
import com.finops.audit.archive.AuditDigestService;
import com.finops.audit.archive.AuditRetentionService;
import com.finops.audit.keycloak.LoginEventImporter;
import com.sun.net.httpserver.HttpServer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.MinIOContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The audit service with real PostgreSQL, Kafka and object storage. As in production it connects
 * as {@code finops_app}. Every test uses its own tenant, so they do not see each other's data.
 */
@SpringBootTest(properties = {
        "management.tracing.export.enabled=false",
        "audit.keycloak.interval=1h", // tests start the import themselves
})
@AutoConfigureMockMvc
@ActiveProfiles("prod") // these settings once switched the migrations off, and nobody noticed
@Testcontainers
class AuditServiceIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18")
            .withInitScript("create-app-role.sql");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");

    @Container
    static final MinIOContainer MINIO = new MinIOContainer(DockerImageName.parse(
                    new ImageFromDockerfile("finops/minio:test", false)
                            .withFileFromPath(".", Path.of("../docker/minio")).get())
            .asCompatibleSubstituteFor("minio/minio"));

    static final Map<String, String> KEYCLOAK_ANSWERS = new HashMap<>();
    static final HttpServer KEYCLOAK = startKeycloakStub();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "finops_app");
        registry.add("spring.datasource.password", () -> "app");
        registry.add("spring.liquibase.user", POSTGRES::getUsername);
        registry.add("spring.liquibase.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("minio.endpoint", MINIO::getS3URL);
        registry.add("minio.access-key", MINIO::getUserName);
        registry.add("minio.secret-key", MINIO::getPassword);
        registry.add("audit.keycloak.url", () -> "http://localhost:" + KEYCLOAK.getAddress().getPort());
    }

    @AfterAll
    static void stopKeycloak() {
        KEYCLOAK.stop(0);
    }

    @Autowired MockMvc mvc;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate appJdbc;
    @Autowired AuditDigestService digests;
    @Autowired AuditRetentionService retention;
    @Autowired LoginEventImporter logins;

    private final String tenant = "t-" + UUID.randomUUID();

    // ── Storing events ────────────────────────────────────────────────

    @Test
    @DisplayName("writes the description of the API, see contracts/README.md")
    void describeApi() throws Exception {
        String api = mvc.perform(MockMvcRequestBuilders.get("/v3/api-docs")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonMapper pretty = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
        Path file = Files.createDirectories(Path.of("../contracts/openapi")).resolve("audit.json");
        Files.writeString(file, pretty.writeValueAsString(pretty.readTree(api)) + "\n");
    }

    @Test
    void eventIsStoredWithAllFields() throws Exception {
        UUID entity = UUID.randomUUID();
        Map<String, Object> event = event("REVIEW_DECISION", "MATCH");
        event.put("entityId", entity.toString());
        event.put("previousState", Map.of("status", "PROPOSED"));
        event.put("newState", Map.of("status", "CONFIRMED"));
        send(event);
        waitForEntries(1);

        search("")
                .andExpect(jsonPath("$.content[0].eventType").value("REVIEW_DECISION"))
                .andExpect(jsonPath("$.content[0].entityId").value(entity.toString()))
                .andExpect(jsonPath("$.content[0].actor").value("user-1"))
                .andExpect(jsonPath("$.content[0].previousState.status").value("PROPOSED"))
                .andExpect(jsonPath("$.content[0].newState.status").value("CONFIRMED"));
    }

    @Test
    void repeatedDeliveryIsStoredOnce() throws Exception {
        Map<String, Object> event = event("A", "CREATE");
        send(event);
        send(event);
        send(event("B", "CREATE"));
        waitForEntries(2);
        search("").andExpect(jsonPath("$.page.totalElements").value(2));
    }

    @Test
    @DisplayName("incomplete events and invalid JSON go to the dead-letter topic, later events are still stored")
    void unusableEventsAreNotLost() throws Exception {
        Map<String, Object> incomplete = event("NO_ACTOR", "CREATE");
        incomplete.remove("actor");
        incomplete.put("marker", tenant);
        send(incomplete);
        kafka.send("finops.audit.events", tenant, "{not json " + tenant);
        send(event("GOOD", "CREATE"));

        waitForEntries(1);
        assertThat(readDeadLetters(2)).hasSize(2);
    }

    // ── Access ────────────────────────────────────────────────────────

    @Test
    void onlyAdminsAndAuditorsMayRead() throws Exception {
        mvc.perform(get("/api/v1/audit")).andExpect(status().isUnauthorized());
        mvc.perform(as(get("/api/v1/audit"), "ANALYST", tenant)).andExpect(status().isForbidden());
        mvc.perform(as(get("/api/v1/audit"), "AUDITOR", tenant)).andExpect(status().isOk());
        mvc.perform(as(get("/api/v1/audit?entityType={text}", "\0"), "AUDITOR", tenant)).andExpect(status().isBadRequest());
    }

    @Test
    void tenantsAreSeparatedByTheDatabase() throws Exception {
        send(event("SECRET", "CREATE"));
        waitForEntries(1);

        mvc.perform(as(get("/api/v1/audit"), "ADMIN", "other"))
                .andExpect(jsonPath("$.page.totalElements").value(0));
        // Plain SQL without a tenant sees nothing either
        assertThat(appJdbc.queryForObject("SELECT count(*) FROM audit_log", Long.class)).isZero();
    }

    @Test
    void filtersAreApplied() throws Exception {
        send(event("ONE", "CREATE"));
        Map<String, Object> second = event("TWO", "MATCH");
        second.put("actor", "user-2");
        send(second);
        waitForEntries(2);

        search("?action=MATCH").andExpect(jsonPath("$.content[*].eventType").value("TWO"));
        search("?actor=user-1").andExpect(jsonPath("$.content[*].eventType").value("ONE"));
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        search("?from=" + today + "&to=" + today).andExpect(jsonPath("$.page.totalElements").value(2));
        search("?to=" + today.minusDays(1)).andExpect(jsonPath("$.page.totalElements").value(0));
    }

    // ── Tamper evidence ───────────────────────────────────────────────

    @Test
    void databaseRefusesChanges() throws Exception {
        send(event("A", "CREATE"));
        waitForEntries(1);
        for (JdbcTemplate db : List.of(appJdbc, owner())) {
            assertThatThrownBy(() -> db.update("UPDATE audit_log SET actor = 'x'")).isNotNull();
            assertThatThrownBy(() -> db.update("DELETE FROM audit_log")).isNotNull();
            assertThatThrownBy(() -> db.execute("TRUNCATE audit_log")).isNotNull();
        }
        verify(true);
    }

    @Test
    void aChangedEntryIsFound() throws Exception {
        storeThreeEntries();
        verify(true).andExpect(jsonPath("$.entries").value(3));

        withoutTriggers("UPDATE audit_log SET actor = 'someone else' WHERE tenant_id = ? AND chain_seq = 2");
        verify(false).andExpect(jsonPath("$.brokenAt").value(2));
    }

    @Test
    void aRemovedEntryIsFoundAlsoAtTheEnd() throws Exception {
        storeThreeEntries();
        withoutTriggers("DELETE FROM audit_log WHERE tenant_id = ? AND chain_seq = 3");
        verify(false).andExpect(jsonPath("$.brokenAt").value(3));
    }

    @Test
    @DisplayName("rewriting the whole chain is found by comparing it with the digest in object storage")
    void aRewrittenChainIsFound() throws Exception {
        storeThreeEntries();
        digests.storeDigest();
        verify(true).andExpect(jsonPath("$.digest").value("MATCH"));

        // What an attacker with full database access could do: change an entry and recalculate
        // every hash after it, including the chain head
        owner().execute("""
                DO $$
                DECLARE r audit_log%%ROWTYPE; prev TEXT := repeat('0', 64);
                BEGIN
                  ALTER TABLE audit_log DISABLE TRIGGER USER;
                  UPDATE audit_log SET actor = 'someone else' WHERE tenant_id = '%1$s' AND chain_seq = 1;
                  FOR r IN SELECT * FROM audit_log WHERE tenant_id = '%1$s' ORDER BY chain_seq LOOP
                    r.prev_hash := prev;
                    prev := audit_row_hash(prev, r.chain_seq, r.tenant_id, r.id, r.event_id, r.event_type,
                      r.entity_type, r.entity_id, r.action, r.actor, r.previous_state, r.new_state,
                      r.metadata, r.ip_address, r.trace_id, r.created_at);
                    UPDATE audit_log SET prev_hash = r.prev_hash, row_hash = prev WHERE id = r.id;
                  END LOOP;
                  UPDATE audit_chain_head SET row_hash = prev WHERE tenant_id = '%1$s';
                  ALTER TABLE audit_log ENABLE TRIGGER USER;
                END $$""".formatted(tenant));

        verify(false).andExpect(jsonPath("$.brokenAt").isEmpty())
                .andExpect(jsonPath("$.digest").value("MISMATCH"));
    }

    // ── Retention ─────────────────────────────────────────────────────

    @Test
    void oldMonthsAreArchivedAndTheChainStaysVerifiable() throws Exception {
        LocalDate old = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1).minusMonths(20);
        owner().query("SELECT audit_create_partitions(?, 3)", rs -> { }, old);
        for (int month : new int[]{20, 15, 1}) {
            Map<String, Object> event = event("MONTH_" + month, "CREATE");
            event.put("occurredAt", LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1).minusMonths(month)
                    .atStartOfDay(ZoneOffset.UTC).toInstant().toString());
            send(event);
        }
        waitForEntries(3);

        retention.archiveOldMonths();

        search("").andExpect(jsonPath("$.content[*].eventType").value("MONTH_1"));
        verify(true).andExpect(jsonPath("$.entries").value(1));
        assertThat(owner().queryForList("SELECT object_key FROM audit_archives WHERE tenant_id = ? ORDER BY month",
                String.class, tenant)).hasSize(2).allMatch(key -> key.startsWith("archive/"));
        // A recent month cannot be dropped, not even through the function
        assertThatThrownBy(() -> appJdbc.query("SELECT audit_drop_month(?, 'k', 'h')", rs -> { },
                LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1))).hasMessageContaining("may not be dropped");
    }

    // ── Logins ────────────────────────────────────────────────────────

    @Test
    void loginsAreCopiedFromKeycloakOnce() throws Exception {
        UUID user = UUID.randomUUID();
        KEYCLOAK_ANSWERS.put("/realms/finops/protocol/openid-connect/token", "{\"access_token\":\"t\"}");
        KEYCLOAK_ANSWERS.put("/admin/realms/finops/organizations/members/" + user + "/organizations",
                "[{\"alias\":\"" + tenant + "\"}]");
        KEYCLOAK_ANSWERS.put("/admin/realms/finops/events", """
                [{"id":"%s","time":%d,"type":"LOGIN","userId":"%s","ipAddress":"10.0.0.1"},
                 {"id":"%s","time":%d,"type":"LOGIN_ERROR","userId":"%s","error":"invalid_user_credentials"},
                 {"id":"%s","time":%d,"type":"LOGIN_ERROR","error":"user_not_found"}]
                """.formatted(UUID.randomUUID(), System.currentTimeMillis(), user,
                UUID.randomUUID(), System.currentTimeMillis(), user,
                UUID.randomUUID(), System.currentTimeMillis()));

        logins.importEvents();
        logins.importEvents();

        search("").andExpect(jsonPath("$.page.totalElements").value(2));
        search("?action=LOGIN").andExpect(jsonPath("$.content[0].ipAddress").value("10.0.0.1"));
        search("?action=LOGIN_FAILED")
                .andExpect(jsonPath("$.content[0].metadata.error").value("invalid_user_credentials"));
    }

    // ── Helpers ───────────────────────────────────────────────────────

    private Map<String, Object> event(String type, String action) {
        return new HashMap<>(Map.of(
                "eventId", UUID.randomUUID().toString(), "tenantId", tenant, "eventType", type,
                "entityType", "Batch", "entityId", UUID.randomUUID().toString(),
                "action", action, "actor", "user-1", "occurredAt", Instant.now().toString()));
    }

    private void send(Map<String, Object> event) {
        kafka.send("finops.audit.events", tenant, json.writeValueAsString(event));
    }

    private void storeThreeEntries() {
        for (String type : List.of("A", "B", "C")) {
            send(event(type, "CREATE"));
        }
        waitForEntries(3);
    }

    private void waitForEntries(int count) {
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> assertThat(owner().queryForObject(
                "SELECT count(*) FROM audit_log WHERE tenant_id = ?", Integer.class, tenant)).isEqualTo(count));
    }

    private ResultActions search(String query) throws Exception {
        return mvc.perform(as(get("/api/v1/audit" + query), "AUDITOR", tenant)).andExpect(status().isOk());
    }

    private ResultActions verify(boolean intact) throws Exception {
        return mvc.perform(as(get("/api/v1/audit/verify"), "AUDITOR", tenant)).andExpect(status().isOk())
                .andExpect(jsonPath("$.intact").value(intact));
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String role, String org) {
        return request.with(jwt().jwt(token -> token.claim("organization", List.of(org)))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role)));
    }

    /** The database owner, for what the service itself must not be able to do. */
    private static JdbcTemplate owner() {
        return new JdbcTemplate(new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    private void withoutTriggers(String sql) {
        owner().execute("ALTER TABLE audit_log DISABLE TRIGGER USER");
        owner().update(sql, tenant);
        owner().execute("ALTER TABLE audit_log ENABLE TRIGGER USER");
    }

    private List<String> readDeadLetters(int count) {
        List<String> found = new java.util.ArrayList<>();
        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + tenant,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class))) {
            consumer.subscribe(List.of("finops.audit.events-dlt"));
            await().atMost(Duration.ofSeconds(40)).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(record -> {
                    if (record.value().contains(tenant)) found.add(record.value());
                });
                return found.size() >= count;
            });
        }
        return found;
    }

    private static HttpServer startKeycloakStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                byte[] body = KEYCLOAK_ANSWERS.getOrDefault(exchange.getRequestURI().getPath(), "[]")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
