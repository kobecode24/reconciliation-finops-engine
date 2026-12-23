package com.finops.worker.service;

import com.finops.worker.domain.entity.MatchGroup;
import com.finops.worker.matching.BreakReason;
import com.finops.worker.matching.Side;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** What the business wants to see in Grafana. Counts over all tenants, never amounts or names. */
@Component
class BusinessMetrics {

    private final MeterRegistry metrics;
    private final JdbcClient jdbc;
    private volatile Stats stats = new Stats(0, 0, 0, 0);

    BusinessMetrics(MeterRegistry metrics, JdbcClient jdbc) {
        this.metrics = metrics;
        this.jdbc = jdbc;
        gauge("finops.breaks.open", "Items without a match", Stats::openItems);
        gauge("finops.breaks.overdue", "Open items past their due date", Stats::overdueItems);
        gauge("finops.proposals.pending", "Matches that wait for a second person", Stats::pendingProposals);
        gauge("finops.batches.stuck", "Files that are being imported for more than 15 minutes", Stats::unfinishedBatches);
    }

    private void gauge(String name, String description, Function<Stats, Long> value) {
        Gauge.builder(name, () -> value.apply(stats)).description(description).register(metrics);
    }

    @Scheduled(fixedDelayString = "${metrics.business.interval:15000}")
    void refresh() {
        stats = jdbc.sql("SELECT * FROM business_stats()").query(Stats.class).single();
    }

    /** @param side null for a file with both sides */
    void imported(Side side, long rows) {
        metrics.counter("finops.transactions.imported", "side", side == null ? "BOTH" : side.name()).increment(rows);
    }

    void failed() {
        metrics.counter("finops.batches.failed").increment();
    }

    void matched(Map<MatchGroup, List<UUID>> groups) {
        groups.forEach((group, members) -> metrics.counter("finops.transactions.matched", "rule", group.getRule().name(),
                "result", group.isDiscrepancy() ? "discrepancy" : "matched").increment(members.size()));
    }

    void unmatched(Collection<BreakReason> reasons) {
        reasons.stream().collect(Collectors.groupingBy(Function.identity(), Collectors.counting())).forEach((reason, count) ->
                metrics.counter("finops.transactions.unmatched", "reason", reason.name()).increment(count));
    }

    void decided(MatchGroup group) {
        metrics.counter("finops.proposals.decided", "rule", group.getRule().name(), "result", group.getStatus().name()).increment();
    }

    record Stats(long openItems, long overdueItems, long pendingProposals, long unfinishedBatches) {
    }
}
