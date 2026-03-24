package com.finops.worker.domain.repository;

import com.finops.worker.domain.entity.FxRate;
import com.finops.worker.domain.entity.FxRateId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Repository for FX rate cache entries.
 */
public interface FxRateRepository extends JpaRepository<FxRate, FxRateId> {

    /**
     * Find cached rate for a specific date and currency pair.
     */
    Optional<FxRate> findByRateDateAndFromCurrencyAndToCurrency(
            LocalDate rateDate, String fromCurrency, String toCurrency);
}
