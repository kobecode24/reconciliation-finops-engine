package com.finops.worker.service;

import org.springframework.beans.factory.annotation.Autowired;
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

    /** Measured with a million transactions: 600 MB are in use while they are being matched. */
    private static final int BYTES_PER_ITEM = 630;

    /** What fits if a run has the memory for itself. */
    private final int most;
    /** What several runs may use together. The rest is for everything else the worker does. */
    private final int limit;
    private final Semaphore free;

    @Autowired
    ItemBudget() {
        this(Runtime.getRuntime().maxMemory());
    }

    ItemBudget(long heap) {
        this.most = (int) Math.min(Integer.MAX_VALUE, heap / BYTES_PER_ITEM);
        this.limit = most / 2;
        this.free = new Semaphore(limit, true); // in order, or a large run would wait for ever
    }

    /**
     * @throws BusyException     if there is no room within the given time
     * @throws TooLargeException if there will never be
     */
    public <T> T with(long items, Duration patience, Supplier<T> work) {
        if (items > most) {
            throw new TooLargeException(items, most);
        }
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
