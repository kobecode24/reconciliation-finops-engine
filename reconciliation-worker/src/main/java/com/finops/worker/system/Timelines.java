package com.finops.worker.system;

import com.finops.common.tenant.TenantContext;
import com.finops.worker.service.RunQueries;
import com.finops.worker.system.TemporalQueries.Activity;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * What happened in one reconciliation, step by step. Temporal keeps the steps of all organizations together. So
 * the database is asked first, and it finds only runs of the caller's own organization.
 */
@Service
public class Timelines {

    static final String IMPORT = "ImportImportFile";
    static final String MATCH = "RunMatch";
    static final String SUGGEST = "RunSuggest";
    static final String REQUEST_REVIEW = "RunRequestReview";
    static final String COMPLETE = "RunComplete";

    /** A run can look at the open items of many files. */
    private static final int MAX_FILES = 10;
    /** Runs that could have asked the model at the same time. */
    private static final int MAX_NEIGHBOURS = 10;

    public enum Kind { IMPORT, MATCHING, AI, REVIEW, COMPLETION, SIGN_OFF }

    public enum Progress { WAITING, RUNNING, DONE, FAILED }

    /**
     * @param fileId     only for an import
     * @param waitingSince when the step was ready to begin
     * @param startedAt  null while no worker has taken it
     * @param finishedAt null while it is not finished
     * @param attempts   1 if it worked at once. Null for steps of people
     */
    public record Step(Kind kind, @Schema(nullable = true) UUID fileId, Instant waitingSince, @Schema(nullable = true) Instant startedAt,
                       @Schema(nullable = true) Instant finishedAt, @Schema(nullable = true) Integer attempts, Progress progress) {
    }

    /**
     * @param questions   answers the model gave during this run. Not measured if another run asked at the same time, because
     *                    nobody notes which run asked a question
     * @param suggestions matches that were proposed because of it, or because of earlier decisions of people
     * @param accepted    of these, confirmed by a person
     */
    public record Ai(Measured questions, Measured suggestions, Measured accepted) {
    }

    /**
     * @param state       NO_ANSWER: Temporal has not answered. NOT_MEASURED: it has forgotten the run, it keeps finished ones for 30 days
     * @param filesLeftOut files whose import is not in the list
     */
    public record Timeline(UUID runId, Measured.State state, @Schema(nullable = true) Instant measuredAt, List<Step> steps, Ai ai, int filesLeftOut) {
    }

    private record Suggestions(long all, long accepted) {
    }

    private record Neighbour(UUID id) {
    }

    private record Key(String tenant, UUID run) {
    }

    private final RunQueries runs;
    private final TemporalQueries temporal;
    private final JdbcClient jdbc;
    private final Asking asking;
    private final Cache<Key, Source<Timeline>> timelines = Caffeine.newBuilder().expireAfterAccess(Duration.ofMinutes(5)).maximumSize(1_000).build();

    Timelines(RunQueries runs, TemporalQueries temporal, JdbcClient jdbc, Asking asking) {
        this.runs = runs;
        this.temporal = temporal;
        this.jdbc = jdbc;
        this.asking = asking;
    }

    public Timeline of(UUID runId) {
        runs.run(runId); // not found for another organization, and that before anything else is asked
        Source<Timeline> source = timelines.get(new Key(TenantContext.require(), runId), key ->
                asking.source("timeline", () -> TenantContext.call(key.tenant(), () -> build(key.run()))));
        return source.read(asking.all(List.of(source)))
                .map(answer -> withTime(answer.value(), answer.time()))
                .orElseGet(() -> new Timeline(runId, Measured.State.NO_ANSWER, null, List.of(),
                        new Ai(Measured.SILENT, Measured.SILENT, Measured.SILENT), 0));
    }

    private static Timeline withTime(Timeline line, Instant time) {
        boolean known = line.steps().stream().anyMatch(step -> step.kind() != Kind.SIGN_OFF);
        return new Timeline(line.runId(), known ? Measured.state(time) : Measured.State.NOT_MEASURED, time, line.steps(), line.ai(), line.filesLeftOut());
    }

    private Timeline build(UUID runId) {
        Instant now = Instant.now();
        RunQueries.RunView run = runs.run(runId);
        List<UUID> files = runs.statements(runId).stream().sorted(Comparator.comparing(RunQueries.StatementView::createdAt).reversed())
                .map(RunQueries.StatementView::id).toList();
        List<Step> steps = new ArrayList<>();
        int shown = 0;
        for (UUID file : files.stream().limit(MAX_FILES).toList()) {
            List<Step> imports = temporal.activities("import-" + file).stream().filter(step -> step.type().equals(IMPORT))
                    .map(step -> step(Kind.IMPORT, file, step)).toList();
            steps.addAll(imports);
            shown += imports.isEmpty() ? 0 : 1;
        }
        List<Activity> activities = temporal.activities("run-" + runId);
        for (Activity activity : activities) {
            switch (activity.type()) {
                case MATCH -> steps.add(step(Kind.MATCHING, null, activity));
                case SUGGEST -> steps.add(step(Kind.AI, null, activity));
                case REQUEST_REVIEW -> steps.add(review(activity, activities));
                case COMPLETE -> steps.add(step(Kind.COMPLETION, null, activity));
                default -> { } // counting and reminding are no steps of the work
            }
        }
        steps.sort(Comparator.comparing(Step::waitingSince));
        if (run.signedOffAt() != null) {
            steps.add(new Step(Kind.SIGN_OFF, null, run.signedOffAt(), run.signedOffAt(), run.signedOffAt(), null, Progress.DONE));
        }
        return new Timeline(runId, Measured.State.MEASURED, now, steps, ai(run, activities, now), files.size() - shown);
    }

    private static Step step(Kind kind, UUID file, Activity activity) {
        Progress progress = activity.failed() ? Progress.FAILED : activity.finishedAt() != null ? Progress.DONE
                : activity.startedAt() != null ? Progress.RUNNING : Progress.WAITING;
        return new Step(kind, file, activity.scheduledAt(), activity.startedAt(), activity.finishedAt(), activity.attempts(), progress);
    }

    /** People decide from the moment when they were asked until the run can be completed. */
    private static Step review(Activity asked, List<Activity> all) {
        Instant start = asked.finishedAt() == null ? asked.scheduledAt() : asked.finishedAt();
        Instant end = all.stream().filter(step -> step.type().equals(COMPLETE)).map(Activity::scheduledAt).findFirst().orElse(null);
        return new Step(Kind.REVIEW, null, start, start, end, null, end == null ? Progress.WAITING : Progress.DONE);
    }

    private Ai ai(RunQueries.RunView run, List<Activity> activities, Instant now) {
        Suggestions suggestions = jdbc.sql("""
                        SELECT count(*) AS all, count(*) FILTER (WHERE status IN ('CONFIRMED', 'UNMATCH_PROPOSED')) AS accepted
                        FROM match_groups WHERE run_id = :run AND rule = 'AI'""")
                .param("run", run.id()).query(Suggestions.class).single();
        Activity asked = activities.stream().filter(step -> step.type().equals(SUGGEST) && step.startedAt() != null).findFirst().orElse(null);
        Measured questions = asked == null || somebodyElseAsked(run, asked, now) ? Measured.NOT : Measured.of(jdbc.sql("""
                        SELECT count(*) FROM ai_answers WHERE created_at BETWEEN :start AND :end""")
                .param("start", Timestamp.from(asked.scheduledAt())).param("end", Timestamp.from(end(asked, now)))
                .query(Long.class).single(), now);
        return new Ai(questions, Measured.of(suggestions.all(), now), Measured.of(suggestions.accepted(), now));
    }

    /** Only runs of the same organization can: the answers of the others are not visible here. */
    private boolean somebodyElseAsked(RunQueries.RunView run, Activity asked, Instant now) {
        List<Neighbour> others = jdbc.sql("""
                        SELECT id FROM reconciliation_runs WHERE id <> :run AND created_at < :end AND created_at > :start
                        ORDER BY created_at DESC LIMIT :limit""")
                .param("run", run.id()).param("end", Timestamp.from(end(asked, now)))
                .param("start", Timestamp.from(asked.scheduledAt().minus(Duration.ofHours(12)))) // longer than all attempts of a step
                .param("limit", MAX_NEIGHBOURS + 1).query(Neighbour.class).list();
        return others.size() > MAX_NEIGHBOURS || others.stream()
                .flatMap(other -> temporal.activities("run-" + other.id()).stream())
                .filter(step -> step.type().equals(SUGGEST))
                .anyMatch(step -> step.scheduledAt().isBefore(end(asked, now)) && end(step, now).isAfter(asked.scheduledAt()));
    }

    private static Instant end(Activity step, Instant now) {
        return step.finishedAt() == null ? now : step.finishedAt();
    }
}
