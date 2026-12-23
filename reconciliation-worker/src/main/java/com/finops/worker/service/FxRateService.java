package com.finops.worker.service;

import com.finops.worker.matching.ExchangeRates;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

/**
 * Reference rates of the European Central Bank from frankfurter.dev, kept in the database. For
 * weekends and holidays the service returns the rate of the last business day.
 */
@Slf4j
@Service
public class FxRateService implements ExchangeRates {

    private static final Duration PAUSE = Duration.ofMinutes(1);

    private final JdbcClient jdbc;
    private final RestClient api;
    /** Asking again for each of a thousand items would hold up a run while the service is down. */
    private volatile Instant pauseUntil = Instant.MIN;

    public FxRateService(JdbcClient jdbc, RestClient.Builder builder, @Value("${fx.url}") String url) {
        this.jdbc = jdbc;
        this.api = builder.baseUrl(url).build();
    }

    @Override
    public Optional<BigDecimal> rate(String from, String to, LocalDate date) {
        if (from.equals(to)) {
            return Optional.of(BigDecimal.ONE);
        }
        Optional<BigDecimal> stored = jdbc.sql("""
                        SELECT rate FROM fx_rates
                        WHERE rate_date = :date AND from_currency = :from AND to_currency = :to""")
                .param("date", date).param("from", from).param("to", to)
                .query(BigDecimal.class).optional();
        return stored.isPresent() ? stored : fetch(from, to, date);
    }

    private Optional<BigDecimal> fetch(String from, String to, LocalDate date) {
        if (Instant.now().isBefore(pauseUntil)) {
            return Optional.empty();
        }
        Rates response;
        try {
            response = api.get()
                    .uri("/v1/{date}?base={from}&symbols={to}", date, from, to)
                    .retrieve().body(Rates.class);
        } catch (RestClientException e) {
            log.warn("No rate {} to {} for {}: {}", from, to, date, e.getMessage());
            if (!(e instanceof HttpClientErrorException)) { // 4xx is about this rate, not about the service
                pauseUntil = Instant.now().plus(PAUSE);
            }
            return Optional.empty();
        }
        BigDecimal rate = response == null || response.rates() == null ? null : response.rates().get(to);
        if (rate == null) {
            return Optional.empty();
        }
        // The rate of a day is published in the afternoon; until then it may still change
        if (date.isBefore(LocalDate.now(ZoneOffset.UTC))) {
            jdbc.sql("""
                            INSERT INTO fx_rates (rate_date, from_currency, to_currency, rate)
                            VALUES (:date, :from, :to, :rate) ON CONFLICT DO NOTHING""")
                    .param("date", date).param("from", from).param("to", to).param("rate", rate)
                    .update();
        }
        return Optional.of(rate);
    }

    record Rates(Map<String, BigDecimal> rates) {
    }
}
