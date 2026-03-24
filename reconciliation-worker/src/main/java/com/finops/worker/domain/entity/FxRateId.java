package com.finops.worker.domain.entity;

import lombok.*;

import java.io.Serializable;
import java.time.LocalDate;

/**
 * Composite primary key for {@link FxRate} entity.
 * Key: (rateDate, fromCurrency, toCurrency)
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class FxRateId implements Serializable {
    private LocalDate rateDate;
    private String fromCurrency;
    private String toCurrency;
}
