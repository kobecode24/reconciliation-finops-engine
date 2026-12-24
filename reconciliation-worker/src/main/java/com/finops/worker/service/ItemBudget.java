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

    /**
     * What a transaction needs besides its texts, with some room for the rest of the worker. Measured
     * with 915,066 real payments, see MatcherMemoryTest.
     */
    static final int BYTES_PER_ITEM = 550;
    /** Permits are kilobytes, because their number is an int. */
    private static final int UNIT = 1024;

    /** @param characters length of all texts of the items together */
    public record Size(long items, long characters) {
        long bytes() {
            return items * BYTES_PER_ITEM + characters;
        }
    }

    /** What fits if a run has the memory for itself. */
    private final long most;
    /** What several runs may use together. The rest is for everything else the worker does. */
    private final int limit;
    private final Semaphore free;

    @Autowired
    ItemBudget() {
        this(Runtime.getRuntime().maxMemory());
    }

    ItemBudget(long heap) {
        this.most = heap;
        this.limit = (int) Math.min(Integer.MAX_VALUE, heap / 2 / UNIT);
        this.free = new Semaphore(limit, true); // in order, or a large run would wait for ever
    }

    /**
     * @throws BusyException     if there is no room within the given time
     * @throws TooLargeException if there will never be
     */
    public <T> T with(Size size, Duration patience, Supplier<T> work) {
        if (size.bytes() > most) {
            throw new TooLargeException(size.items(), most * size.items() / size.bytes());
        }
        int share = (int) Math.min(limit, size.bytes() / UNIT + 1);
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
