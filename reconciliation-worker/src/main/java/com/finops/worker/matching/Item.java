package com.finops.worker.matching;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** What the matching needs to know about a transaction. Text fields can be null. */
public record Item(UUID id, Side side, BigDecimal amount, String currency, LocalDate date,
                   String reference, String name, String description) {
}
