package com.finops.worker.service;

import com.finops.worker.domain.entity.MatchGroup;
import com.finops.worker.domain.enums.GroupStatus;
import com.finops.worker.matching.BreakReason;
import com.finops.worker.matching.MatchRule;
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
        startAtZero();
    }

    /** Prometheus sees no increase if a counter appears with its first value. */
    private void startAtZero() {
        for (Side side : Side.values()) {
            imported(side, 0);
        }
        imported(null, 0);
        for (MatchRule rule : MatchRule.values()) {
            matched(rule, false, 0);
            matched(rule, true, 0);
        }
        for (BreakReason reason : BreakReason.values()) {
            unmatched(reason, 0);
        }
        for (String work : List.of("import", "run")) {
            for (Result result : Result.values()) {
                finished(work, result, 0);
            }
        }
        for (GroupStatus status : List.of(GroupStatus.CONFIRMED, GroupStatus.REJECTED)) {
            decided(MatchRule.AI, status, 0);
        }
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

    /** Files that a user has to repair are refused. Only errors are our fault and count against the SLO. */
    enum Result { COMPLETED, REFUSED, ERROR }

    /** @param what "import" or "run" */
    void finished(String what, Result result) {
        finished(what, result, 1);
    }

    private void finished(String what, Result result, int count) {
        metrics.counter("finops.work.finished", "work", what, "result", result.name()).increment(count);
    }

    void matched(Map<MatchGroup, List<UUID>> groups) {
        groups.forEach((group, members) -> matched(group.getRule(), group.isDiscrepancy(), members.size()));
    }

    private void matched(MatchRule rule, boolean discrepancy, int count) {
        metrics.counter("finops.transactions.matched", "rule", rule.name(),
                "result", discrepancy ? "discrepancy" : "matched").increment(count);
    }

    void unmatched(Collection<BreakReason> reasons) {
        reasons.stream().collect(Collectors.groupingBy(Function.identity(), Collectors.counting())).forEach(this::unmatched);
    }

    private void unmatched(BreakReason reason, long count) {
        metrics.counter("finops.transactions.unmatched", "reason", reason.name()).increment(count);
    }

    void decided(MatchGroup group) {
        decided(group.getRule(), group.getStatus(), 1);
    }

    private void decided(MatchRule rule, GroupStatus status, int count) {
        metrics.counter("finops.proposals.decided", "rule", rule.name(), "result", status.name()).increment(count);
    }

    record Stats(long openItems, long overdueItems, long pendingProposals, long unfinishedBatches) {
    }
}
