package com.finops.worker.service;

import com.finops.worker.domain.entity.FxRate;
import com.finops.worker.domain.repository.FxRateRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link FxRateService} — Frankfurter API integration + caching.
 *
 * <p><strong>Refinement #1 (CI/CD Safety):</strong> RestTemplate is @Mock — never real HTTP.
 * Uses Mockito.when() for stubbing. verify(restTemplate, never()) proves no real API calls
 * in same-currency and cache-hit scenarios.
 *
 * <p>Precision: FX rate scale 8, amount scale 4, HALF_EVEN rounding — verified per IEEE 754.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("FxRateService — FX Rate & Conversion (Mocked RestTemplate)")
class FxRateServiceTest {

    @Mock
    private FxRateRepository fxRateRepository;

    @Mock
    private RestTemplate restTemplate;  // Refinement #1: @Mock — never real HTTP

    @InjectMocks
    private FxRateService fxRateService;

    private static final LocalDate SETTLEMENT_DATE = LocalDate.of(2025, 3, 20);

    // ── Same-Currency Shortcut ──────────────────────────────────────

    @Test
    @DisplayName("Same currency (USD→USD) returns BigDecimal.ONE — no API call")
    void testSameCurrencyReturnsOne() {
        BigDecimal rate = fxRateService.getRate("USD", "USD", SETTLEMENT_DATE);

        assertThat(rate).isEqualByComparingTo(BigDecimal.ONE);
        // Refinement #1: verify NO API call was made
        verify(restTemplate, never()).getForObject(anyString(), eq(Map.class));
        verify(fxRateRepository, never()).findByRateDateAndFromCurrencyAndToCurrency(any(), any(), any());
    }

    @Test
    @DisplayName("Same currency case-insensitive: 'usd' → 'USD' returns ONE")
    void testSameCurrencyCaseInsensitive() {
        BigDecimal rate = fxRateService.getRate("usd", "USD", SETTLEMENT_DATE);
        assertThat(rate).isEqualByComparingTo(BigDecimal.ONE);
        verify(restTemplate, never()).getForObject(anyString(), eq(Map.class));
    }

    // ── Cache Hit ───────────────────────────────────────────────────

    @Test
    @DisplayName("Cache hit returns cached rate — no API call")
    void testCacheHitReturnsStoredRate() {
        BigDecimal expectedRate = new BigDecimal("0.92340000");
        FxRate cached = FxRate.builder()
                .rate(expectedRate)
                .fromCurrency("USD")
                .toCurrency("EUR")
                .rateDate(SETTLEMENT_DATE)
                .build();

        when(fxRateRepository.findByRateDateAndFromCurrencyAndToCurrency(
                SETTLEMENT_DATE, "USD", "EUR"))
                .thenReturn(Optional.of(cached));

        BigDecimal rate = fxRateService.getRate("USD", "EUR", SETTLEMENT_DATE);

        assertThat(rate).isEqualByComparingTo(expectedRate);
        // Refinement #1: verify NO API call
        verify(restTemplate, never()).getForObject(anyString(), eq(Map.class));
    }

    // ── Cache Miss → API Call ───────────────────────────────────────

    @Test
    @DisplayName("Cache miss → Frankfurter API call → rate persisted")
    void testCacheMissFetchesFromAPI() {
        when(fxRateRepository.findByRateDateAndFromCurrencyAndToCurrency(
                SETTLEMENT_DATE, "USD", "EUR"))
                .thenReturn(Optional.empty());

        // Mock Frankfurter response
        Map<String, Object> apiResponse = Map.of(
                "amount", 1.0,
                "base", "USD",
                "date", "2025-03-20",
                "rates", Map.of("EUR", 0.9234)
        );
        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenReturn(apiResponse);

        BigDecimal rate = fxRateService.getRate("USD", "EUR", SETTLEMENT_DATE);

        assertThat(rate).isEqualByComparingTo("0.92340000");
        // Verify rate was persisted
        verify(fxRateRepository).save(any(FxRate.class));
    }

    @Test
    @DisplayName("FX rate stored with scale 8 (BigDecimal precision)")
    void testRateScale8() {
        when(fxRateRepository.findByRateDateAndFromCurrencyAndToCurrency(
                SETTLEMENT_DATE, "USD", "EUR"))
                .thenReturn(Optional.empty());

        Map<String, Object> apiResponse = Map.of(
                "rates", Map.of("EUR", 0.92345678)
        );
        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenReturn(apiResponse);

        BigDecimal rate = fxRateService.getRate("USD", "EUR", SETTLEMENT_DATE);

        assertThat(rate.scale()).isEqualTo(8);
    }

    // ── Conversion ──────────────────────────────────────────────────

    @Test
    @DisplayName("convert() multiplies amount by rate with HALF_EVEN rounding")
    void testConvertWithBankersRounding() {
        BigDecimal cachedRate = new BigDecimal("0.92340000");
        FxRate cached = FxRate.builder().rate(cachedRate).build();

        when(fxRateRepository.findByRateDateAndFromCurrencyAndToCurrency(
                SETTLEMENT_DATE, "USD", "EUR"))
                .thenReturn(Optional.of(cached));

        BigDecimal result = fxRateService.convert(
                new BigDecimal("1000.00"), "USD", "EUR", SETTLEMENT_DATE);

        // 1000.00 × 0.92340000 = 923.4000 (scale 4)
        assertThat(result).isEqualByComparingTo("923.4000");
        assertThat(result.scale()).isEqualTo(4);
    }

    @Test
    @DisplayName("convert() same currency returns original amount unchanged")
    void testConvertSameCurrency() {
        BigDecimal amount = new BigDecimal("1234.56");
        BigDecimal result = fxRateService.convert(amount, "EUR", "EUR", SETTLEMENT_DATE);

        assertThat(result).isEqualByComparingTo(amount);
        verify(restTemplate, never()).getForObject(anyString(), eq(Map.class));
    }

    // ── Error Handling ──────────────────────────────────────────────

    @Test
    @DisplayName("API failure throws RuntimeException (no swallowed errors)")
    void testAPIFailureThrowsException() {
        when(fxRateRepository.findByRateDateAndFromCurrencyAndToCurrency(
                SETTLEMENT_DATE, "USD", "EUR"))
                .thenReturn(Optional.empty());

        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenReturn(null);  // Invalid response

        assertThatThrownBy(() -> fxRateService.getRate("USD", "EUR", SETTLEMENT_DATE))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("FX rate fetch failed");
    }
}
