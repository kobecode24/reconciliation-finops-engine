package com.finops.notification;

import com.finops.notification.config.WebSocketConfig;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.messaging.converter.StringMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.kafka.test.utils.ContainerTestUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.RestClient;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.lang.reflect.Type;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** Events on Kafka reach the browser, a mailbox and Slack, and only those of the right tenant. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@Timeout(90)
class NotificationServiceIntegrationTest {

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");

    @Container
    static final GenericContainer<?> MAILPIT = new GenericContainer<>("axllent/mailpit:v1.35.1")
            .withExposedPorts(1025, 8025);

    static final List<String> SLACK_POSTS = new CopyOnWriteArrayList<>();
    static final HttpServer SLACK = startSlackStub();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.mail.host", MAILPIT::getHost);
        registry.add("spring.mail.port", () -> MAILPIT.getMappedPort(1025));
        registry.add("notification.slack.enabled", () -> "true");
        registry.add("notification.slack.webhook-url",
                () -> "http://localhost:" + SLACK.getAddress().getPort() + "/hook");
    }

    @AfterAll
    static void stopSlack() {
        SLACK.stop(0);
    }

    @LocalServerPort int port;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired KafkaListenerEndpointRegistry listeners;
    @Autowired JsonMapper json;
    @MockitoBean JwtDecoder jwtDecoder;

    private final String tenant = "t-" + UUID.randomUUID();

    @Test
    void anEventReachesEveryChannel() throws Exception {
        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        subscribe(connect(tenant), tenant, received);
        String recipient = tenant + "@example.com";

        send(event("RUN_COMPLETED", recipient,
                Map.of("name", "March <!channel>", "matched", 8, "discrepancies", 1, "open", 2)));

        assertThat(json.readTree(received.poll(30, TimeUnit.SECONDS)).path("message").asString())
                .isEqualTo("March <!channel>: 8 matched, 1 discrepancies, 2 open");
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(mailbox(recipient)).contains("[FinOps] Reconciliation completed");
            assertThat(SLACK_POSTS).anyMatch(post -> post.contains(tenant)
                    && post.contains("&lt;!channel&gt;") && !post.contains("<!channel>"));
        });
    }

    @Test
    void otherTenantsReceiveNothing() throws Exception {
        String other = "t-" + UUID.randomUUID();
        BlockingQueue<String> mine = new LinkedBlockingQueue<>();
        BlockingQueue<String> theirs = new LinkedBlockingQueue<>();
        subscribe(connect(tenant), tenant, mine);
        subscribe(connect(other), other, theirs);

        send(event("BREAKS_OVERDUE", null, Map.of("count", 3)));

        assertThat(mine.poll(30, TimeUnit.SECONDS)).contains("3 open items");
        assertThat(theirs.poll(1, TimeUnit.SECONDS)).isNull();
    }

    @Test
    @DisplayName("subscribing to another tenant's topic closes the connection")
    void foreignTopicIsRefused() throws Exception {
        StompSession session = connect(tenant);
        session.subscribe(WebSocketConfig.topicOf("somebody-else"), new Collector(new LinkedBlockingQueue<>()));
        await().atMost(Duration.ofSeconds(10)).until(() -> !session.isConnected());
    }

    @Test
    void connectionNeedsAValidToken() {
        when(jwtDecoder.decode("expired")).thenThrow(new BadJwtException("expired"));
        assertThatThrownBy(() -> connectWith(null)).isInstanceOf(ExecutionException.class);
        assertThatThrownBy(() -> connectWith("Bearer expired")).isInstanceOf(ExecutionException.class);
    }

    @Test
    void anUnusableEventDoesNotStopTheChannels() throws Exception {
        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        subscribe(connect(tenant), tenant, received);

        kafka.send("finops.notification.events", tenant, "{not json");
        send(event("BREAKS_OVERDUE", null, Map.of("count", 7)));

        assertThat(received.poll(40, TimeUnit.SECONDS)).contains("7 open items");
    }

    // ── Helpers ───────────────────────────────────────────────────────

    private Map<String, Object> event(String type, String recipient, Map<String, Object> state) {
        Map<String, Object> event = new HashMap<>(Map.of(
                "eventId", UUID.randomUUID().toString(), "tenantId", tenant, "eventType", type,
                "entityId", UUID.randomUUID().toString(), "newState", state));
        event.put("recipientEmail", recipient);
        return event;
    }

    private void send(Map<String, Object> event) {
        // The channels start reading at the end of the topic
        listeners.getListenerContainers().forEach(container -> ContainerTestUtils.waitForAssignment(container, 3));
        kafka.send("finops.notification.events", tenant, json.writeValueAsString(event));
    }

    private StompSession connect(String organization) throws Exception {
        when(jwtDecoder.decode(organization)).thenReturn(Jwt.withTokenValue(organization)
                .header("alg", "none").subject("user").claim("organization", List.of(organization)).build());
        return connectWith("Bearer " + organization);
    }

    private StompSession connectWith(String authorization) throws Exception {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new StringMessageConverter());
        StompHeaders headers = new StompHeaders();
        if (authorization != null) {
            headers.add("Authorization", authorization);
        }
        return client.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(), headers,
                new StompSessionHandlerAdapter() { }).get(10, TimeUnit.SECONDS);
    }

    private static void subscribe(StompSession session, String tenant, BlockingQueue<String> target) throws Exception {
        session.subscribe(WebSocketConfig.topicOf(tenant), new Collector(target));
        Thread.sleep(300); // the simple broker does not confirm subscriptions
    }

    private static String mailbox(String recipient) {
        return RestClient.create("http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025))
                .get().uri("/api/v1/search?query=to:{to}", recipient).retrieve().body(String.class);
    }

    private record Collector(BlockingQueue<String> target) implements StompFrameHandler {
        @Override
        public Type getPayloadType(StompHeaders headers) {
            return String.class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
            target.add((String) payload);
        }
    }

    private static HttpServer startSlackStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/hook", exchange -> {
                SLACK_POSTS.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
