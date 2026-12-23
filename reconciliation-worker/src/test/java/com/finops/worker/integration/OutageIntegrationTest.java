package com.finops.worker.integration;

import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.toxiproxy.ToxiproxyContainer;
import software.amazon.awssdk.core.exception.SdkClientException;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** The database, the storage and Kafka become slow or disappear while files are being processed. */
class OutageIntegrationTest extends IntegrationTest {

    private static final int FILES = 4;
    private static final int ROWS = 2_000;

    private static final ToxiproxyContainer TOXIPROXY = new ToxiproxyContainer("ghcr.io/shopify/toxiproxy:2.13.0");
    private static final Proxy DATABASE;
    private static final Proxy STORAGE;
    /** In front of the proxy of the database. */
    private static final SilentProxy SILENT;

    static {
        TOXIPROXY.start();
        try {
            ToxiproxyClient client = new ToxiproxyClient(TOXIPROXY.getHost(), TOXIPROXY.getControlPort());
            DATABASE = client.createProxy("database", "0.0.0.0:8666", address(POSTGRES) + ":5432");
            STORAGE = client.createProxy("storage", "0.0.0.0:8667", address(MINIO) + ":9000");
            SILENT = new SilentProxy(TOXIPROXY.getHost(), TOXIPROXY.getMappedPort(8666));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void throughTheProxy(DynamicPropertyRegistry registry) {
        registry.add("test.database", () -> "localhost:" + SILENT.port());
        registry.add("test.storage", () -> "http://" + TOXIPROXY.getHost() + ":" + TOXIPROXY.getMappedPort(8667));
        registry.add("spring.datasource.hikari.data-source-properties.socketTimeout", () -> 5);
        registry.add("spring.datasource.hikari.data-source-properties.options", () -> "-c idle_in_transaction_session_timeout=5000");
    }

    @AfterEach
    void repair() throws IOException {
        for (Proxy proxy : List.of(DATABASE, STORAGE)) {
            proxy.enable();
            for (var toxic : proxy.toxics().getAll()) {
                toxic.remove();
            }
        }
    }

    @Test
    @DisplayName("the database is gone for 8 seconds in the middle of imports: no row is lost or doubled")
    void databaseDisappears() throws Exception {
        List<UUID> batches = uploadFiles();
        Thread.sleep(400);
        DATABASE.disable();
        assertThatThrownBy(() -> jdbc.queryForObject("SELECT 1", Integer.class)).isInstanceOf(DataAccessException.class);
        Thread.sleep(8_000);
        DATABASE.enable();
        assertComplete(batches);
    }

    @Test
    @DisplayName("the database vanishes without closing its connections, as when its machine dies: nobody waits for ever")
    void databaseVanishes() throws Exception {
        List<UUID> batches = uploadFiles();
        Thread.sleep(400);
        assertThat(SILENT.silence()).isPositive();
        assertComplete(batches);
    }

    @Test
    @DisplayName("the database answers 50 ms late: everything takes longer, nothing fails")
    void databaseIsSlow() throws Exception {
        DATABASE.toxics().latency("slow", ToxicDirection.DOWNSTREAM, 50);
        UUID account = createAccount("Slow", "EUR");
        importFile(account, "BANK", "bank.csv", file(1, "bank"));
        importFile(account, "ERP", "erp.csv", file(1, "erp"));
        UUID run = startRun(account, "2026-01-01", "2026-12-31");
        assertThat(waitForRun(run, "COMPLETED").get("open").asInt()).isZero();
    }

    @Test
    @DisplayName("the storage breaks off in the middle of a file and stays away: the import starts again")
    void storageDisappears() throws Exception {
        STORAGE.toxics().limitData("break-off", ToxicDirection.DOWNSTREAM, 20_000);
        List<UUID> batches = uploadFilesPastTheProxy();
        Thread.sleep(3_000);
        STORAGE.disable();
        assertThatThrownBy(() -> storage.open("x")).isInstanceOf(SdkClientException.class);
        assertThat(batches).anyMatch(batch -> !imported(batch));
        Thread.sleep(5_000);
        STORAGE.toxics().get("break-off").remove();
        STORAGE.enable();
        assertComplete(batches);
    }

    @Test
    @DisplayName("Kafka hangs: work goes on, and every event arrives once it is back")
    void kafkaHangs() throws Exception {
        List<UUID> batches = uploadFiles();
        batches.forEach(batch -> waitForBatch(batch, "IMPORTED"));
        var docker = KAFKA.getDockerClient();
        docker.pauseContainerCmd(KAFKA.getContainerId()).exec();
        UUID account;
        try {
            account = createAccount("While Kafka hangs", "EUR");
            Thread.sleep(6_000);
        } finally {
            docker.unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }
        Set<String> expected = batches.stream().map(UUID::toString).collect(Collectors.toCollection(HashSet::new));
        expected.add(account.toString());
        try (KafkaConsumer<String, String> audit = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(), ConsumerConfig.GROUP_ID_CONFIG, UUID.randomUUID().toString(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"), new StringDeserializer(), new StringDeserializer())) {
            audit.subscribe(List.of("finops.audit.events"));
            await().atMost(Duration.ofSeconds(60)).until(() -> {
                audit.poll(Duration.ofMillis(200)).forEach(record -> expected.remove(record.key()));
                return expected.isEmpty();
            });
        }
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events", Long.class)).isZero());
    }

    private boolean imported(UUID batch) {
        return "IMPORTED".equals(inTenant(() -> jdbc.queryForObject(
                "SELECT status FROM reconciliation_batches WHERE id = ?", String.class, batch)));
    }

    private List<UUID> uploadFiles() throws Exception {
        List<UUID> batches = new ArrayList<>();
        for (int i = 0; i < FILES; i++) {
            batches.add(upload("maker", createAccount("Account " + i, "EUR"), "BANK", "file" + i + ".csv", file(i, "bank")));
        }
        return batches;
    }

    /** The test itself has to get its files into the storage while the proxy is broken. */
    private List<UUID> uploadFilesPastTheProxy() throws Exception {
        STORAGE.toxics().get("break-off").remove();
        List<UUID> batches = uploadFiles();
        STORAGE.toxics().limitData("break-off", ToxicDirection.DOWNSTREAM, 20_000);
        return batches;
    }

    private void assertComplete(List<UUID> batches) {
        for (UUID batch : batches) {
            assertThat(waitForBatch(batch, "IMPORTED").get("totalRecords").asInt()).isEqualTo(ROWS);
        }
        inTenant(() -> {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM transactions", Integer.class)).isEqualTo(FILES * ROWS);
            assertThat(jdbc.queryForObject("SELECT count(DISTINCT (batch_id, row_number)) FROM transactions", Integer.class))
                    .isEqualTo(FILES * ROWS);
            return null;
        });
    }

    private static String file(int number, String side) {
        return "date,amount,reference,counterparty\n" + IntStream.range(0, ROWS)
                .mapToObj(row -> "2026-03-%02d,%d.%02d,REF-%d-%05d,Company %d %s".formatted(1 + row % 28, row + 1, row % 100, number, row, row % 50, side))
                .collect(Collectors.joining("\n"));
    }

    private static String address(GenericContainer<?> container) {
        return container.getContainerInfo().getNetworkSettings().getNetworks().values().iterator().next().getIpAddress();
    }
}
