package com.finops.worker.matching;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

@FunctionalInterface
public interface ExchangeRates {

    /** @return how much one unit of {@code from} is worth in {@code to}, empty if unknown */
    Optional<BigDecimal> rate(String from, String to, LocalDate date);
}
