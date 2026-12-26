package com.finops.gateway;

import org.springframework.http.HttpMethod;
import java.util.ArrayList;
import tools.jackson.databind.JsonNode;
import org.springframework.test.util.ReflectionTestUtils;
import com.finops.gateway.controller.HealthController;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import com.finops.gateway.dto.ClaimCheckEvent;
import com.finops.gateway.dto.UploadTicket;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.kafka.support.serializer.JacksonJsonDeserializer;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MinIOContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.mockJwt;

/**
 * The gateway with real Redis, Kafka and object storage, and a stub in place of the services
 * behind it. The stub answers with the path it was called with.
 */
@SpringBootTest(properties = "app.rate-limit.requests-per-minute=50")
@AutoConfigureWebTestClient(timeout = "30s")
@Testcontainers
class GatewayIntegrationTest {

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");

    // Built from source (cached after the first run): MinIO publishes no images any more
    @Container
    static final MinIOContainer MINIO = new MinIOContainer(DockerImageName.parse(
                    new ImageFromDockerfile("finops/minio:test", false)
                            .withFileFromPath(".", Path.of("../docker/minio")).get())
            .asCompatibleSubstituteFor("minio/minio"));

    static final DisposableServer BACKEND = HttpServer.create().port(0)
            .handle((request, response) -> response.sendString(Mono.just("backend " + request.uri())))
            .bindNow();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String backend = "http://localhost:" + BACKEND.port();
        registry.add("WORKER_BASE_URL", () -> backend);
        registry.add("AUDIT_BASE_URL", () -> backend);
        registry.add("minio.endpoint", MINIO::getS3URL);
        registry.add("minio.access-key", MINIO::getUserName);
        registry.add("minio.secret-key", MINIO::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("management.tracing.export.enabled", () -> "false");
    }

    @AfterAll
    static void stopBackend() {
        BACKEND.disposeNow();
    }

    @Autowired
    private WebTestClient client;

    @Test
    void healthOfTheDependencies() {
        client.get().uri("/api/v1/health").exchange().expectStatus().isOk().expectBody()
                .jsonPath("$.status").isEqualTo("UP")
                .jsonPath("$.components.minio.status").isEqualTo("UP")
                .jsonPath("$.components.kafka.status").isEqualTo("UP");
    }

    @Test
    @DisplayName("the health check is public, so it does not say why something is down")
    void healthDoesNotLeakDetails(@Autowired HealthController health) {
        Object bucket = ReflectionTestUtils.getField(health, "bucket");
        ReflectionTestUtils.setField(health, "bucket", "missing-bucket");
        try {
            client.get().uri("/api/v1/health").exchange().expectBody()
                    .jsonPath("$.status").isEqualTo("DOWN")
                    .jsonPath("$.components.minio.error").isEqualTo("unreachable");
        } finally {
            ReflectionTestUtils.setField(health, "bucket", bucket);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"worker", "audit"})
    @DisplayName("every endpoint of the services behind it can be reached")
    void everyEndpointIsRouted(String service) throws Exception {
        JsonNode paths = new JsonMapper().readTree(Files.readString(Path.of("../contracts/openapi/%s.json".formatted(service)))).get("paths");
        List<String> missing = new ArrayList<>();
        int user = 0;
        for (Map.Entry<String, JsonNode> path : paths.properties()) {
            for (String method : path.getValue().propertyNames()) {
                // Another user for every few calls, because of the rate limit
                byte[] answer = as(service + user++ / 40, "ADMIN").method(HttpMethod.valueOf(method.toUpperCase()))
                        .uri(path.getKey().replaceAll("\\{[^}]+}", "7c9e6679-7425-40de-944b-e07fc1f90ae7")).exchange()
                        .returnResult(byte[].class).getResponseBodyContent();
                if (answer == null || !new String(answer, StandardCharsets.UTF_8).startsWith("backend ")) {
                    missing.add(method + " " + path.getKey());
                }
            }
        }
        assertThat(missing).isEmpty();
    }

    @Test
    @DisplayName("writes the description of the API, see contracts/README.md")
    void describeApi() throws Exception {
        String api = new String(client.get().uri("/v3/api-docs").exchange().expectStatus().isOk().expectBody()
                .returnResult().getResponseBodyContent(), StandardCharsets.UTF_8);
        JsonMapper pretty = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
        Path file = Files.createDirectories(Path.of("../contracts/openapi")).resolve("gateway.json");
        Files.writeString(file, pretty.writeValueAsString(pretty.readTree(api)) + "\n");
    }

    private WebTestClient as(String user, String role) {
        return as(user, role, List.of("acme"));
    }

    private WebTestClient as(String user, String role, List<String> organizations) {
        return client.mutateWith(mockJwt()
                .jwt(jwt -> jwt.subject(user).claim("organization", organizations))
                .authorities(new SimpleGrantedAuthority("ROLE_FINOPS_" + role)));
    }

    // ── Routing and roles ─────────────────────────────────────────────

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/v1/batches", "/api/v1/batches/1/transactions", "/api/v1/runs/1", "/api/v1/review/pending",
            "/api/v1/breaks?status=OPEN", "/api/v1/rules", "/api/v1/accounts"})
    void readsAreRoutedToTheWorker(String uri) {
        as("reader", "CHECKER").get().uri(uri).exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("backend " + uri);
    }

    @Test
    void auditLogIsOnlyForAdminsAndAuditors() {
        as("a", "ANALYST").get().uri("/api/v1/audit").exchange().expectStatus().isForbidden();
        as("b", "AUDITOR").get().uri("/api/v1/audit").exchange().expectStatus().isOk();
    }

    @Test
    void requestsWithoutTokenAreRejected() {
        client.get().uri("/api/v1/batches").exchange().expectStatus().isUnauthorized();
        client.post().uri("/api/v1/batches/initiate").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void unknownPathIs404() {
        as("c", "ADMIN").get().uri("/api/v1/nothing").exchange().expectStatus().isNotFound();
    }

    @Test
    @DisplayName("no other site may embed an answer, also not that of another service or an error")
    void noOtherSiteMayEmbedAnAnswer() {
        for (var answer : List.of(client.get().uri("/api/v1/health"), as("d", "AUDITOR").get().uri("/api/v1/audit"), client.get().uri("/api/v1/runs"))) {
            answer.exchange().expectHeader().valueEquals("Cross-Origin-Resource-Policy", "same-origin");
        }
    }

    @Test
    void onlyConfiguredOriginsMayCallTheApi() {
        client.options().uri("http://gateway/api/v1/batches").header("Origin", "https://evil.example")
                .header("Access-Control-Request-Method", "GET")
                .exchange().expectStatus().isForbidden();
        client.options().uri("http://gateway/api/v1/batches").header("Origin", "http://localhost:5173")
                .header("Access-Control-Request-Method", "GET")
                .exchange().expectStatus().isOk();
    }

    @Test
    void tooManyRequestsAreRejected() {
        WebTestClient user = as("busy", "ADMIN");
        HttpStatus last = null;
        // The limit is per clock minute: twice the limit is enough even if a minute starts meanwhile
        for (int i = 0; i < 101 && last != HttpStatus.TOO_MANY_REQUESTS; i++) {
            last = (HttpStatus) user.get().uri("/api/v1/batches").exchange()
                    .returnResult(String.class).getStatus();
        }
        assertThat(last).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        as("calm", "ADMIN").get().uri("/api/v1/batches").exchange().expectStatus().isOk();
    }

    // ── Upload ────────────────────────────────────────────────────────

    @Test
    @DisplayName("initiate → upload to storage → confirm → event on Kafka")
    void uploadReachesKafka() throws Exception {
        byte[] file = "source_type,transaction_ref\nBANK,1\n".getBytes();
        UUID account = UUID.randomUUID();
        UploadTicket ticket = initiate("maker-1", """
                {"filename":"march.csv","sizeBytes":%d,"accountId":"%s","side":"BANK"}
                """.formatted(file.length, account));

        assertThat(put(ticket, file)).isEqualTo(200);
        confirm("maker-1", ticket).expectStatus().isAccepted();
        confirm("maker-1", ticket).expectStatus().isNotFound(); // already handed over

        ClaimCheckEvent event = readEvent(ticket.batchId());
        assertThat(event.tenantId()).isEqualTo("acme");
        assertThat(event.uploadedBy()).isEqualTo("maker-1");
        assertThat(event.accountId()).isEqualTo(account);
        assertThat(event.side()).isEqualTo("BANK");
        assertThat(event.objectKey()).startsWith("tenants/acme/").endsWith("/march.csv");
    }

    @Test
    void confirmNeedsTheFileAndTheSameUser() {
        UploadTicket ticket = initiate("maker-1", "{\"filename\":\"a.csv\",\"sizeBytes\":5}");

        confirm("maker-1", ticket).expectStatus().isEqualTo(HttpStatus.CONFLICT); // nothing uploaded
        confirm("maker-2", ticket).expectStatus().isNotFound();
    }

    @Test
    void storageRefusesAFileLargerThanAnnounced() throws Exception {
        UploadTicket ticket = initiate("maker-1", "{\"filename\":\"a.csv\",\"sizeBytes\":5}");
        assertThat(put(ticket, new byte[1000])).isEqualTo(403);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"filename\":\"a.exe\",\"sizeBytes\":5}",
            "{\"filename\":\"../a.csv\",\"sizeBytes\":5}",
            "{\"filename\":\"a.csv\",\"sizeBytes\":0}",
            "{\"filename\":\"a.csv\",\"sizeBytes\":5,\"side\":\"BANK\"}",
            "{\"filename\":\"a.csv\",\"sizeBytes\":5,\"openingBalance\":1}"})
    void invalidUploadsAreRejected(String body) {
        initiateCall("maker-1", body, List.of("acme")).expectStatus().isBadRequest()
                .expectBody().jsonPath("$.message").isNotEmpty();
    }

    @Test
    void filesOver50MbAreRejected() {
        initiateCall("maker-1", "{\"filename\":\"a.csv\",\"sizeBytes\":52428801}", List.of("acme"))
                .expectStatus().isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
    }

    @Test
    void uploaderMustBelongToExactlyOneOrganization() {
        String body = "{\"filename\":\"a.csv\",\"sizeBytes\":5}";
        initiateCall("x", body, List.of()).expectStatus().isForbidden();
        initiateCall("x", body, List.of("acme", "globex")).expectStatus().isForbidden();
    }

    // ── Helpers ───────────────────────────────────────────────────────

    private WebTestClient.ResponseSpec initiateCall(String user, String body, List<String> organizations) {
        return as(user, "MAKER", organizations).post().uri("/api/v1/batches/initiate")
                .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    private UploadTicket initiate(String user, String body) {
        return initiateCall(user, body, List.of("acme")).expectStatus().isOk()
                .expectBody(UploadTicket.class).returnResult().getResponseBody();
    }

    private WebTestClient.ResponseSpec confirm(String user, UploadTicket ticket) {
        return as(user, "MAKER").post().uri("/api/v1/batches/{id}/confirm", ticket.batchId()).exchange();
    }

    private static int put(UploadTicket ticket, byte[] content) throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(HttpRequest.newBuilder(URI.create(ticket.presignedUrl()))
                            .PUT(HttpRequest.BodyPublishers.ofByteArray(content)).build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode();
        }
    }

    private static ClaimCheckEvent readEvent(UUID batchId) {
        try (var consumer = new KafkaConsumer<String, ClaimCheckEvent>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + batchId,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, JacksonJsonDeserializer.class,
                JacksonJsonDeserializer.TRUSTED_PACKAGES, "com.finops.gateway.dto"))) {
            consumer.subscribe(List.of("finops.batch.ingestion"));
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (System.nanoTime() < deadline) {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    if (record.value().batchId().equals(batchId)) {
                        return record.value();
                    }
                }
            }
        }
        throw new AssertionError("No event for batch " + batchId);
    }
}
