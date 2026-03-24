package com.finops.worker.domain.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Immutable FX rate cache entry — composite key (date, from, to).
 *
 * <p>Stores ECB reference rates fetched from Frankfurter API.
 * Provides SOX audit trail: auditors can verify "which rate was used?"
 * for any cross-currency reconciliation.
 *
 * <p><strong>Rules:</strong>
 * <ul>
 *   <li>Rate stored as DECIMAL(18,8) — 8 decimal places for FX precision</li>
 *   <li>Rate date = settlement date (NOT current date)</li>
 *   <li>Weekend/holiday dates auto-resolved by Frankfurter API</li>
 *   <li>NEVER use double/float for FX rates</li>
 * </ul>
 */
@Entity
@Table(name = "fx_rates")
@IdClass(FxRateId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FxRate {

    @Id
    @Column(name = "rate_date", nullable = false)
    private LocalDate rateDate;

    @Id
    @Column(name = "from_currency", nullable = false, length = 3)
    private String fromCurrency;

    @Id
    @Column(name = "to_currency", nullable = false, length = 3)
    private String toCurrency;

    @Column(name = "rate", nullable = false, precision = 18, scale = 8)
    private BigDecimal rate;

    @Column(name = "source", nullable = false, length = 50)
    @Builder.Default
    private String source = "ECB_FRANKFURTER";

    @Column(name = "fetched_at", nullable = false)
    @Builder.Default
    private LocalDateTime fetchedAt = LocalDateTime.now();
}
