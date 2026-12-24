package com.finops.worker.matching;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Makes items for one matching. Currencies, dates, names and texts repeat in a million rows, and the
 * database driver makes a new object for each. Recently seen ones are used again. The memory for that
 * is fixed, so rows that are all different cost nothing more.
 */
public final class ItemReader {

    private static final int RECENT = 1 << 16;

    private final Object[] recent = new Object[RECENT];

    public Item item(UUID id, Side side, BigDecimal amount, String currency, LocalDate date, String reference,
                     String name, String description) {
        return new Item(id, side, amount, shared(currency), shared(date), reference, shared(name), shared(description));
    }

    @SuppressWarnings("unchecked") // equal objects have the same class here
    private <T> T shared(T value) {
        if (value == null) {
            return null;
        }
        int hash = value.hashCode();
        int slot = (hash ^ hash >>> 16) & RECENT - 1;
        if (!value.equals(recent[slot])) {
            recent[slot] = value;
        }
        return (T) recent[slot];
    }
}
