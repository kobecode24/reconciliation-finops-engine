package com.finops.worker.ai;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration;
import org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.ResourceAccessException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A model server that accepts the question and then says nothing. */
class OllamaConfigTest {

    private final CountDownLatch end = new CountDownLatch(1);
    private HttpServer server;
    private ApplicationContextRunner application;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/api/chat", exchange -> {
            try {
                end.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.createContext("/api/version", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        application = new ApplicationContextRunner()
                .withInitializer(context -> context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
                .withConfiguration(AutoConfigurations.of(HttpClientAutoConfiguration.class,
                        ImperativeHttpClientAutoConfiguration.class, RestClientAutoConfiguration.class))
                .withUserConfiguration(OllamaConfig.class, OllamaHealthIndicator.class)
                .withPropertyValues("reconciliation.ai.enabled=true", "reconciliation.ai.timeout=500ms",
                        "spring.http.clients.read-timeout=10s", "spring.ai.ollama.base-url=http://localhost:" + server.getAddress().getPort());
    }

    @AfterEach
    void stop() {
        end.countDown();
        server.stop(0);
    }

    @Test
    @DisplayName("a hanging model is given up after the time limit")
    void hangingModel() {
        application.run(context -> {
            OllamaApi api = context.getBean(OllamaApi.class);
            var question = OllamaApi.ChatRequest.builder("m").messages(List.of(
                    OllamaApi.Message.builder(OllamaApi.Message.Role.USER).content("?").build())).build();
            long start = System.nanoTime();
            assertThatThrownBy(() -> api.chat(question)).isInstanceOf(ResourceAccessException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofMillis(400), Duration.ofSeconds(5));
        });
    }

    @Test
    @DisplayName("the health check tells whether the model server answers")
    void health() {
        application.run(context -> {
            OllamaHealthIndicator indicator = context.getBean(OllamaHealthIndicator.class);
            assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
            server.stop(0);
            assertThat(indicator.health().getStatus()).isEqualTo(Status.DOWN);
            assertThat(indicator.health().getDetails()).containsKeys("url", "error");
        });
    }

    @Test
    @DisplayName("without AI there is neither")
    void switchedOff() {
        application.withPropertyValues("reconciliation.ai.enabled=false").run(context ->
                assertThat(context).doesNotHaveBean(OllamaApi.class).doesNotHaveBean(OllamaHealthIndicator.class));
    }
}
