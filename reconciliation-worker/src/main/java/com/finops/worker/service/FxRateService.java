package com.finops.worker.service;

import com.finops.worker.domain.entity.FxRate;
import com.finops.worker.domain.repository.FxRateRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;

/**
 * FX Rate service with Frankfurter API integration and database caching.
 *
 * <p><strong>Integration:</strong> <a href="https://frankfurter.dev/">Frankfurter API</a>
 * — free, open-source, no API key. Backed by ECB reference rates published daily ~16:00 CET.
 *
 * <p><strong>Rate Timing:</strong> Matching a USD invoice to a EUR payment requires
 * the rate from the <strong>Settlement Date</strong>, NOT the current date.
 * If the settlement date falls on a weekend or holiday, Frankfurter automatically
 * returns the nearest previous business day rate.
 *
 * <p><strong>Precision Rules (IEEE 754 compliance):</strong>
 * <ul>
 *   <li>FX rate storage: BigDecimal scale <strong>8</strong> — exact ECB rate</li>
 *   <li>FX conversion: Scale <strong>4</strong> (matches DECIMAL(19,4)),
 *       {@link RoundingMode#HALF_EVEN} (banker's rounding)</li>
 *   <li>NEVER use double/float — 0.1 + 0.1 + 0.1 = 0.30000000000000004</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FxRateService {

    private static final int FX_RATE_SCALE = 8;
    private static final int AMOUNT_SCALE = 4;
    private static final RoundingMode CALC_ROUNDING = RoundingMode.HALF_EVEN;  // Banker's rounding

    private static final String FRANKFURTER_BASE_URL = "https://api.frankfurter.dev/v1";

    private final FxRateRepository fxRateRepository;
    private final RestTemplate restTemplate;

    /**
     * Get the exchange rate for a currency pair on a specific settlement date.
     * Checks database cache first; fetches from Frankfurter API on cache miss.
     *
     * <p>Same-currency requests return 1.0 immediately (no API call needed).
     *
     * @param fromCurrency source currency (ISO 4217, e.g., "USD")
     * @param toCurrency   target currency (ISO 4217, e.g., "EUR")
     * @param settlementDate the date of the transaction settlement
     * @return exchange rate with 8 decimal precision
     */
    public BigDecimal getRate(String fromCurrency, String toCurrency, LocalDate settlementDate) {
        // Same currency = identity rate
        if (fromCurrency.equalsIgnoreCase(toCurrency)) {
            return BigDecimal.ONE;
        }

        String from = fromCurrency.toUpperCase();
        String to = toCurrency.toUpperCase();

        // ── Check cache first ───────────────────────────────────────
        Optional<FxRate> cached = fxRateRepository
                .findByRateDateAndFromCurrencyAndToCurrency(settlementDate, from, to);

        if (cached.isPresent()) {
            log.debug("FX rate cache hit: {} {} → {} = {}", settlementDate, from, to, cached.get().getRate());
            return cached.get().getRate();
        }

        // ── Cache miss: fetch from Frankfurter API ──────────────────
        log.info("FX rate cache miss: fetching {} {} → {} from Frankfurter API", settlementDate, from, to);

        try {
            String url = String.format("%s/%s?base=%s&symbols=%s",
                    FRANKFURTER_BASE_URL, settlementDate, from, to);

            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.getForObject(url, Map.class);

            if (response == null || !response.containsKey("rates")) {
                throw new RuntimeException("Invalid Frankfurter API response for "
                        + from + " → " + to + " on " + settlementDate);
            }

            @SuppressWarnings("unchecked")
            Map<String, Number> rates = (Map<String, Number>) response.get("rates");
            Number rateNumber = rates.get(to);

            if (rateNumber == null) {
                throw new RuntimeException("Rate not found for " + to + " in Frankfurter response");
            }

            BigDecimal rate = new BigDecimal(rateNumber.toString())
                    .setScale(FX_RATE_SCALE, CALC_ROUNDING);

            // ── Persist to cache for audit trail ────────────────────
            FxRate fxRate = FxRate.builder()
                    .rateDate(settlementDate)
                    .fromCurrency(from)
                    .toCurrency(to)
                    .rate(rate)
                    .source("ECB_FRANKFURTER")
                    .fetchedAt(LocalDateTime.now())
                    .build();

            fxRateRepository.save(fxRate);
            log.info("FX rate cached: {} {} → {} = {} (source: ECB_FRANKFURTER)",
                    settlementDate, from, to, rate);

            return rate;

        } catch (Exception e) {
            log.error("Failed to fetch FX rate {} → {} for {}: {}",
                    from, to, settlementDate, e.getMessage());
            throw new RuntimeException("FX rate fetch failed: " + e.getMessage(), e);
        }
    }

    /**
     * Convert an amount from source to target currency at the settlement date rate.
     * Uses HALF_EVEN (banker's rounding) to minimize cumulative error.
     *
     * @param amount         the amount in source currency
     * @param fromCurrency   source currency
     * @param toCurrency     target currency
     * @param settlementDate the settlement date for rate lookup
     * @return converted amount with 4 decimal places (DECIMAL(19,4))
     */
    public BigDecimal convert(BigDecimal amount, String fromCurrency,
                               String toCurrency, LocalDate settlementDate) {
        if (fromCurrency.equalsIgnoreCase(toCurrency)) {
            return amount;
        }
        BigDecimal rate = getRate(fromCurrency, toCurrency, settlementDate);
        return amount.multiply(rate).setScale(AMOUNT_SCALE, CALC_ROUNDING);
    }
}
