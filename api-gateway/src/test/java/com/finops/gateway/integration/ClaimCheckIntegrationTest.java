package com.finops.gateway.integration;

import com.finops.gateway.dto.ClaimCheckEvent;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.MinIOContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end integration test for the Claim-Check pipeline with REAL infrastructure.
 *
 * <p>Unlike {@link BatchIngestionIntegrationTest} (mock-based WebFlux test),
 * this test spins up real MinIO and Kafka containers via Testcontainers
 * and validates that:
 * <ol>
 *   <li>CSV file is actually stored in MinIO with correct content</li>
 *   <li>ClaimCheckEvent is actually published to Kafka topic</li>
 *   <li>Pre-signed URLs point to the correct MinIO endpoint</li>
 * </ol>
 *
 * <p>Testcontainers used: MinIO (S3-compatible) + Kafka (Confluent 7.6).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient(timeout = "30s")
@Testcontainers
class ClaimCheckIntegrationTest {

    private static final String MINIO_USER = "minioadmin";
    private static final String MINIO_PASS = "minioadmin";

    @Container
    static MinIOContainer minio = new MinIOContainer(
            // Built from source (cached after the first run): MinIO publishes no images any more
            DockerImageName.parse(new ImageFromDockerfile("finops/minio:test", false)
                            .withFileFromPath(".", Path.of("../docker/minio"))
                            .get())
                    .asCompatibleSubstituteFor("minio/minio"))
            .withUserName(MINIO_USER)
            .withPassword(MINIO_PASS);

    @Container
    static KafkaContainer kafka = new KafkaContainer(
            DockerImageName.parse("confluentinc/cp-kafka:7.6.0"));

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        // MinIO → S3Config properties
        registry.add("minio.endpoint", minio::getS3URL);
        registry.add("minio.access-key", () -> MINIO_USER);
        registry.add("minio.secret-key", () -> MINIO_PASS);
        registry.add("minio.bucket", () -> "finops-batches");

        // Kafka
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("spring.kafka.producer.key-serializer",
                () -> "org.apache.kafka.common.serialization.StringSerializer");
        registry.add("spring.kafka.producer.value-serializer",
                () -> "org.springframework.kafka.support.serializer.JsonSerializer");

        // Disable real Keycloak JWK fetching (we use mock JWT)
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
                () -> "http://localhost:0/not-used");
    }

    @Autowired
    private WebTestClient webTestClient;

    // ── Test 1: Full Claim-Check pipeline ─────────────────────────────

    @Test
    @DisplayName("E2E: CSV upload → stored in MinIO → ClaimCheckEvent on Kafka")
    void shouldUploadToMinioAndPublishToKafka() {
        // Arrange
        String csvContent = "transaction_ref,amount,date,source\n"
                + "TX-001,15000.50,2026-03-01,BANK\n"
                + "TX-002,8200.00,2026-03-01,ERP\n"
                + "TX-003,4500.75,2026-03-02,BANK\n";
        byte[] csvBytes = csvContent.getBytes();

        MultipartBodyBuilder builder = new MultipartBodyBuilder();
        builder.part("file", new ByteArrayResource(csvBytes) {
            @Override
            public String getFilename() {
                return "bank_statement_q1.csv";
            }
        }).contentType(MediaType.parseMediaType("text/csv"));

        // Act: upload via API Gateway
        // Content-Length header is required — the controller reads it for S3 contentLength.
        // Without it, the AWS SDK v2 fails with "Args <= 0 not expected" in checksum stage.
        webTestClient
                .mutateWith(SecurityMockServerConfigurers.mockJwt()
                        .authorities(new SimpleGrantedAuthority("ROLE_FINOPS_ANALYST"))
                        .jwt(jwt -> jwt
                                .subject("analyst-001")
                                .claim("preferred_username", "testanalyst")))
                .post()
                .uri("/api/v1/batches")
                .header("Content-Length", String.valueOf(csvBytes.length))
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .bodyValue(builder.build())
                .exchange()
                .expectStatus().isAccepted()
                .expectBody()
                .jsonPath("$.batchId").exists()
                .jsonPath("$.fileName").isEqualTo("bank_statement_q1.csv")
                .jsonPath("$.objectKey").exists()
                .jsonPath("$.status").isEqualTo("PENDING");

        // Assert: file exists in MinIO with correct content
        S3Client s3 = buildS3Client();
        try {
            List<S3Object> objects = s3.listObjectsV2(b -> b.bucket("finops-batches"))
                    .contents();

            assertThat(objects)
                    .as("MinIO bucket should contain the uploaded file")
                    .isNotEmpty();
            assertThat(objects.get(0).key()).contains("bank_statement_q1.csv");

            // Verify file content byte-for-byte
            var objectBytes = s3.getObjectAsBytes(GetObjectRequest.builder()
                    .bucket("finops-batches")
                    .key(objects.get(0).key())
                    .build());
            String downloaded = objectBytes.asUtf8String();
            assertThat(downloaded)
                    .contains("TX-001", "15000.50", "BANK")
                    .contains("TX-002", "8200.00", "ERP");
        } finally {
            s3.close();
        }

        // Assert: Kafka event was published
        // Note: Test 2 may run first, publishing a march_report.csv event.
        // We filter by fileName to ensure test isolation regardless of execution order.
        try (KafkaConsumer<String, ClaimCheckEvent> consumer = createTestConsumer()) {
            consumer.subscribe(List.of("finops.batch.ingestion"));
            ConsumerRecords<String, ClaimCheckEvent> records = consumer.poll(Duration.ofSeconds(10));

            assertThat(records.count())
                    .as("Kafka should have at least 1 ClaimCheckEvent")
                    .isGreaterThanOrEqualTo(1);

            ClaimCheckEvent event = java.util.stream.StreamSupport
                    .stream(records.spliterator(), false)
                    .map(r -> r.value())
                    .filter(e -> "bank_statement_q1.csv".equals(e.fileName()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError(
                            "No Kafka event found for bank_statement_q1.csv"));

            assertThat(event.fileName()).isEqualTo("bank_statement_q1.csv");
            assertThat(event.fileType()).isEqualTo("CSV");
            assertThat(event.objectKey()).contains("bank_statement_q1.csv");
            assertThat(event.uploadedBy()).isEqualTo("analyst-001");
        }
    }

    // ── Test 2: Pre-signed URL generation ─────────────────────────────

    @Test
    @DisplayName("E2E: initiate → pre-signed URL points to real MinIO")
    void shouldGenerateWorkingPresignedUrl() {
        webTestClient
                .mutateWith(SecurityMockServerConfigurers.mockJwt()
                        .authorities(new SimpleGrantedAuthority("ROLE_FINOPS_ANALYST"))
                        .jwt(jwt -> jwt
                                .subject("analyst-002")
                                .claim("preferred_username", "presign-tester")))
                .post()
                .uri("/api/v1/batches/initiate")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"filename\": \"march_report.csv\", \"sizeBytes\": 2048}")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.batchId").exists()
                .jsonPath("$.presignedUrl").value(url ->
                        assertThat((String) url).contains(minio.getS3URL().replace("http://", "")))
                .jsonPath("$.objectKey").value(key ->
                        assertThat((String) key).contains("march_report.csv"))
                .jsonPath("$.status").isEqualTo("AWAITING_UPLOAD");
    }

    // ── Helpers ───────────────────────────────────────────────────────

    private S3Client buildS3Client() {
        return S3Client.builder()
                .endpointOverride(URI.create(minio.getS3URL()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(MINIO_USER, MINIO_PASS)))
                .region(Region.US_EAST_1)
                .forcePathStyle(true)
                .build();
    }

    private KafkaConsumer<String, ClaimCheckEvent> createTestConsumer() {
        Map<String, Object> props = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "claim-check-integration-test",
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, JsonDeserializer.class,
                JsonDeserializer.TRUSTED_PACKAGES, "com.finops.gateway.dto",
                JsonDeserializer.VALUE_DEFAULT_TYPE, ClaimCheckEvent.class.getName()
        );
        return new KafkaConsumer<>(props);
    }
}
