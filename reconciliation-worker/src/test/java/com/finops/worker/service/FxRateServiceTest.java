package com.finops.worker.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class FxRateServiceTest {

    private static final LocalDate DAY = LocalDate.of(2026, 3, 10);

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18");

    private final List<String> calls = new ArrayList<>();
    private String answer = "{\"base\":\"EUR\",\"date\":\"2026-03-10\",\"rates\":{\"USD\":1.0825}}";
    private int status = 200;
    private HttpServer server;
    private FxRateService service;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            calls.add(exchange.getRequestURI().toString());
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, answer.length());
            exchange.getResponseBody().write(answer.getBytes());
            exchange.close();
        });
        server.start();
        JdbcClient jdbc = JdbcClient.create(new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        jdbc.sql("DROP TABLE IF EXISTS fx_rates").update();
        jdbc.sql("CREATE TABLE fx_rates (rate_date DATE, from_currency TEXT, to_currency TEXT, rate NUMERIC(18,8), PRIMARY KEY (rate_date, from_currency, to_currency))").update();
        service = new FxRateService(jdbc, RestClient.builder(), "http://localhost:" + server.getAddress().getPort());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void rateIsFetchedOnceAndStored() {
        assertThat(service.rate("EUR", "USD", DAY).orElseThrow()).isEqualByComparingTo("1.0825");
        assertThat(service.rate("EUR", "USD", DAY).orElseThrow()).isEqualByComparingTo("1.0825");
        assertThat(calls).containsExactly("/v1/2026-03-10?base=EUR&symbols=USD");
    }

    @Test
    void sameCurrencyNeedsNoCall() {
        assertThat(service.rate("EUR", "EUR", DAY).orElseThrow()).isEqualByComparingTo("1");
        assertThat(calls).isEmpty();
    }

    @Test
    void unknownCurrencyOrOutageGivesNoRate() {
        answer = "{\"rates\":{}}";
        assertThat(service.rate("EUR", "XXX", DAY)).isEmpty();
        status = 404;
        assertThat(service.rate("EUR", "XXX", DAY)).isEmpty();
        status = 500;
        assertThat(service.rate("EUR", "USD", DAY)).isEmpty();
        assertThat(calls).hasSize(3);
    }

    @Test
    @DisplayName("while the service is down, a run does not ask it for every item")
    void pauseAfterOutage() {
        status = 500;
        for (int day = 1; day <= 20; day++) {
            assertThat(service.rate("EUR", "USD", DAY.withDayOfMonth(day))).isEmpty();
        }
        assertThat(calls).hasSize(1);
    }
}
