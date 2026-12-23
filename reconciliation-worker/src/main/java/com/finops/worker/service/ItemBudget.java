package com.finops.worker.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Matching holds all transactions of a run in memory. This keeps all runs and previews of this
 * instance together below a limit; whoever does not fit waits. A run that is larger than the limit
 * gets all of it, so it runs alone.
 */
@Component
public class ItemBudget {

    private final int limit;
    private final Semaphore free;

    ItemBudget(@Value("${reconciliation.max-items-in-memory}") int limit) {
        this.limit = limit;
        this.free = new Semaphore(limit, true); // in order, or a large run would wait for ever
    }

    /** @throws BusyException if there is no room within the given time */
    public <T> T with(long items, Duration patience, Supplier<T> work) {
        int share = (int) Math.min(limit, Math.max(1, items));
        try {
            if (!free.tryAcquire(share, patience.toMillis(), TimeUnit.MILLISECONDS)) {
                throw busy();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw busy();
        }
        try {
            return work.get();
        } finally {
            free.release(share);
        }
    }

    private static BusyException busy() {
        return new BusyException("Large reconciliations are running at the moment. Try again in a few minutes");
    }
}
