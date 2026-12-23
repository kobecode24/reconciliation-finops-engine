package com.finops.worker.service;

import com.finops.common.tenant.TenantContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Numbers for the start page. They count all transactions of a tenant, and every open dashboard asks
 * for them again and again, so one answer serves everybody for a few seconds.
 */
@Service
public class BatchStats {

    private final JdbcClient jdbc;
    private final long maxAgeNanos;
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();

    BatchStats(JdbcClient jdbc, @Value("${stats.max-age}") Duration maxAge) {
        this.jdbc = jdbc;
        this.maxAgeNanos = maxAge.toNanos();
    }

    private record Entry(Stats stats, long time, AtomicBoolean counting) {
    }

    /** While one request counts again, all others get the last numbers and do not wait. */
    public Stats current() {
        String tenant = TenantContext.require();
        Entry entry = cache.computeIfAbsent(tenant, t -> counted());
        if (System.nanoTime() - entry.time() < maxAgeNanos || !entry.counting().compareAndSet(false, true)) {
            return entry.stats();
        }
        try {
            Entry fresh = counted();
            cache.put(tenant, fresh);
            return fresh.stats();
        } finally {
            entry.counting().set(false);
        }
    }

    private Entry counted() {
        return new Entry(count(), System.nanoTime(), new AtomicBoolean());
    }

    private Stats count() {
        return jdbc.sql("""
                        SELECT (SELECT count(*) FROM reconciliation_batches) AS total_batches,
                               (SELECT count(*) FROM reconciliation_batches WHERE status = 'IMPORTED') AS imported_batches,
                               (SELECT count(*) FROM reconciliation_batches WHERE status IN ('PENDING', 'PROCESSING', 'NEEDS_REVIEW')) AS processing_batches,
                               (SELECT count(*) FROM reconciliation_batches WHERE status = 'FAILED') AS failed_batches,
                               t.total AS transactions, t.matched, t.discrepancies,
                               CASE WHEN t.total = 0 THEN NULL ELSE round(100.0 * (t.matched + t.discrepancies) / t.total, 1) END AS match_rate,
                               (SELECT count(*) FROM breaks WHERE status = 'OPEN') AS open_items,
                               (SELECT count(*) FROM breaks WHERE status = 'OPEN' AND due_date < current_date) AS overdue_items,
                               (SELECT count(*) FROM match_groups WHERE status IN ('PROPOSED', 'UNMATCH_PROPOSED')) AS pending_reviews
                        FROM (SELECT count(*) AS total, count(*) FILTER (WHERE match_status = 'MATCHED') AS matched,
                                     count(*) FILTER (WHERE match_status = 'DISCREPANCY') AS discrepancies
                              FROM transactions WHERE system_to = '9999-12-31T23:59:59Z') t""")
                .query(Stats.class).single();
    }

    /** @param matchRate percent of all transactions, null without any */
    public record Stats(long totalBatches, long importedBatches, long processingBatches, long failedBatches, long transactions,
                 long matched, long discrepancies, BigDecimal matchRate, long openItems, long overdueItems,
                 long pendingReviews) {
    }
}
