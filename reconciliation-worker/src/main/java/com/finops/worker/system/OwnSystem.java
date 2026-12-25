package com.finops.worker.system;

import com.finops.common.tenant.TenantContext;
import com.finops.worker.service.EventPublisher;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.temporal.api.workflow.v1.PendingActivityInfo;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * The path of the work for one organization. The numbers come from its own rows, which row-level security
 * separates. Prometheus and the queue of Temporal count all organizations together, so nothing of them is
 * shown here except whether a service answers.
 */
@Service
public class OwnSystem {

    /** More runs at the same moment are not looked up one by one. Then the page says that it does not know. */
    private static final int MAX_RUNS = 50;

    public enum Step { UPLOAD, STORAGE, KAFKA, IMPORT, MATCHING, AI, REVIEW, AUDIT }

    /**
     * A step of the path. A number that makes no sense for a step is null, for example nothing waits in the storage.
     *
     * @param lastDay finished in the last 24 hours
     * @param failed  failed in the last 24 hours
     * @param total   kept there
     */
    public record StepView(Step step, @Schema(nullable = true) Measured waiting, @Schema(nullable = true) Measured running,
                           @Schema(nullable = true) Measured lastDay, @Schema(nullable = true) Measured failed,
                           @Schema(nullable = true) Measured total) {
    }

    public record SystemView(List<StepView> path, List<Services.ServiceView> services) {
    }

    private record Rows(long files, long filesOfTheDay, long eventsWaiting, long auditWaiting, long importsWaiting, long importsRunning,
                        long importsDone, long importsFailed, long runsDone, long runsFailed, long answers, long reviewsWaiting,
                        long reviewsDone) {
    }

    /** @param known false if there are too many runs to look at each */
    private record Runs(boolean known, int matchingWaits, int matching, int aiWaits, int ai) {
    }

    private record Sources(Source<Rows> rows, Source<Runs> runs) {
    }

    private final JdbcClient jdbc;
    private final TemporalQueries temporal;
    private final Services services;
    private final Asking asking;
    private final Cache<String, Sources> tenants = Caffeine.newBuilder().expireAfterAccess(Duration.ofMinutes(10)).maximumSize(10_000).build();

    OwnSystem(JdbcClient jdbc, TemporalQueries temporal, Services services, Asking asking) {
        this.jdbc = jdbc;
        this.temporal = temporal;
        this.services = services;
        this.asking = asking;
    }

    public SystemView current() {
        String tenant = TenantContext.require();
        Sources sources = tenants.get(tenant, name -> new Sources(
                asking.source("database", () -> TenantContext.call(name, () -> rows(name))),
                asking.source("runs", () -> TenantContext.call(name, this::runs))));
        services.ask();
        long until = asking.all(List.of(sources.rows(), sources.runs()));
        var rows = sources.rows().read(until).orElse(null);
        var runs = sources.runs().read(until).orElse(null);
        return new SystemView(List.of(
                new StepView(Step.UPLOAD, null, Measured.NOT, number(rows, Rows::filesOfTheDay), null, null),
                new StepView(Step.STORAGE, null, null, null, null, number(rows, Rows::files)),
                new StepView(Step.KAFKA, number(rows, Rows::eventsWaiting), null, null, null, null),
                new StepView(Step.IMPORT, number(rows, Rows::importsWaiting), number(rows, Rows::importsRunning),
                        number(rows, Rows::importsDone), number(rows, Rows::importsFailed), null),
                new StepView(Step.MATCHING, running(runs, Runs::matchingWaits), running(runs, Runs::matching),
                        number(rows, Rows::runsDone), number(rows, Rows::runsFailed), null),
                new StepView(Step.AI, running(runs, Runs::aiWaits), running(runs, Runs::ai), number(rows, Rows::answers), null, null),
                new StepView(Step.REVIEW, number(rows, Rows::reviewsWaiting), null, number(rows, Rows::reviewsDone), null, null),
                new StepView(Step.AUDIT, number(rows, Rows::auditWaiting), null, null, null, null)),
                services.healthOnly(until));
    }

    private static <T> Measured number(Source.Answer<T> answer, Function<T, Number> value) {
        return answer == null ? Measured.SILENT : Measured.of(value.apply(answer.value()), answer.time());
    }

    private static Measured running(Source.Answer<Runs> answer, Function<Runs, Number> value) {
        return answer != null && !answer.value().known() ? Measured.NOT : number(answer, value);
    }

    /** Row-level security protects every table here but the outbox, which has no owner. So that one names the tenant. */
    private Rows rows(String tenant) {
        return jdbc.sql("""
                        SELECT b.*, r.*, o.*,
                               (SELECT count(*) FROM ai_answers WHERE created_at > now() - interval '1 day') AS answers,
                               (SELECT count(*) FROM match_groups WHERE status IN ('PROPOSED', 'UNMATCH_PROPOSED')) AS reviews_waiting,
                               (SELECT count(*) FROM match_groups WHERE decided_at > now() - interval '1 day') AS reviews_done
                        FROM (SELECT count(*) AS files,
                                     count(*) FILTER (WHERE created_at > now() - interval '1 day') AS files_of_the_day,
                                     count(*) FILTER (WHERE status = 'PENDING') AS imports_waiting,
                                     count(*) FILTER (WHERE status = 'PROCESSING') AS imports_running,
                                     count(*) FILTER (WHERE status = 'IMPORTED' AND completed_at > now() - interval '1 day') AS imports_done,
                                     count(*) FILTER (WHERE status = 'FAILED' AND created_at > now() - interval '1 day') AS imports_failed
                              FROM reconciliation_batches) b,
                             (SELECT count(*) FILTER (WHERE status IN ('AWAITING_REVIEW', 'COMPLETED')) AS runs_done,
                                     count(*) FILTER (WHERE status = 'FAILED') AS runs_failed
                              FROM reconciliation_runs WHERE created_at > now() - interval '1 day') r,
                             (SELECT count(*) FILTER (WHERE topic <> :audit) AS events_waiting,
                                     count(*) FILTER (WHERE topic = :audit) AS audit_waiting
                              FROM outbox_events WHERE payload ->> 'tenantId' = :tenant) o""")
                .param("audit", EventPublisher.AUDIT_TOPIC).param("tenant", tenant)
                .query(Rows.class).single();
    }

    /** The database only says that a run is being matched. Temporal knows if the rules or the model are at work. */
    private Runs runs() {
        List<UUID> open = jdbc.sql("SELECT id FROM reconciliation_runs WHERE status = 'MATCHING' LIMIT :limit")
                .param("limit", MAX_RUNS + 1).query(UUID.class).list();
        if (open.size() > MAX_RUNS) {
            return new Runs(false, 0, 0, 0, 0);
        }
        int matchingWaits = 0;
        int matching = 0;
        int aiWaits = 0;
        int ai = 0;
        for (UUID run : open) {
            List<PendingActivityInfo> steps = temporal.pending("run-" + run);
            boolean running = steps.stream().anyMatch(TemporalQueries::isRunning);
            if (steps.stream().anyMatch(step -> step.getActivityType().getName().equals(Timelines.SUGGEST))) {
                ai += running ? 1 : 0;
                aiWaits += running ? 0 : 1;
            } else { // also a run whose workflow has not begun yet
                matching += running ? 1 : 0;
                matchingWaits += running ? 0 : 1;
            }
        }
        return new Runs(true, matchingWaits, matching, aiWaits, ai);
    }
}
