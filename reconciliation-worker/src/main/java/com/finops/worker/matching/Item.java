package com.finops.worker.matching;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.UUID;

import static java.util.Comparator.naturalOrder;
import static java.util.Comparator.nullsFirst;

/** What the matching needs to know about a transaction. Text fields can be null. */
public record Item(UUID id, Side side, BigDecimal amount, String currency, LocalDate date,
                   String reference, String name, String description) {

    /**
     * Decides when everything else is equal. Not the id: the rows get new ones with every upload, and the same files have to
     * give the same result. If two items have the same content, it makes no difference which one it is.
     */
    public static final Comparator<Item> BY_CONTENT = Comparator.comparing(Item::date).thenComparing(Item::amount)
            .thenComparing(Item::reference, nullsFirst(naturalOrder())).thenComparing(Item::name, nullsFirst(naturalOrder()))
            .thenComparing(Item::description, nullsFirst(naturalOrder())).thenComparing(Item::id);
}
