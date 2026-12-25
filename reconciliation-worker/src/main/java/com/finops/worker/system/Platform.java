package com.finops.worker.system;

import com.finops.worker.system.Prometheus.Alert;
import com.finops.worker.system.Services.ServiceDetail;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Totals over all organizations, for the person who runs the platform and belongs to none of them. Counts
 * only, never a name or an amount.
 */
@Service
public class Platform {

    /**
     * Every line is one question to Prometheus. "or 0 * ..." gives a zero only if the thing was really counted and did not
     * happen. Without a line about it there is no answer, and the page says so.
     */
    public enum Key {
        ROWS_PER_SECOND("sum(rate(finops_transactions_imported_total[1m]))"),
        WORKERS("sum(up{service=\"reconciliation-worker\"})"),
        STEPS_WAITING(null), // Temporal knows it itself
        STEPS_RUNNING("sum(temporal_worker_task_slots_used{worker_type=\"ActivityWorker\"})"),
        KAFKA_DELAY("sum(kafka_consumer_fetch_manager_records_lag)"),
        EVENTS_WAITING("max(finops_outbox_pending)"),
        REVIEWS_WAITING("max(finops_proposals_pending)"),
        DATABASE_COPIES("sum(pg_replication_slot_slot_is_active) + max(pg_up)"),
        SECONDS_PER_ANSWER("sum(rate(finops_ai_answer_seconds_sum[15m])) / sum(rate(finops_ai_answer_seconds_count[15m]))"),
        ERRORS_PER_MINUTE("60 * (sum(rate(http_server_requests_seconds_count{outcome=\"SERVER_ERROR\"}[5m])) or 0 * sum(rate(http_server_requests_seconds_count[5m])))"),
        FAILED_WORK("sum(increase(finops_work_finished_total{result=\"ERROR\"}[1h]))"),
        DEAD_LETTERS("sum(increase(finops_dlq_received_total[1h])) or 0 * sum(kafka_consumer_fetch_manager_records_lag)");

        final String query;

        Key(String query) {
            this.query = query;
        }
    }

    public record Figure(Key key, Measured value) {
    }

    /** @param measuredAt null if nobody watches here, or if there is no answer. Then an empty list does not mean that everything is fine */
    public record Alerts(@Schema(nullable = true) Instant measuredAt, Measured.State state, List<Alert> list) {
    }

    /** Addresses for the browser. Null if there is none in this installation */
    public record Links(@Schema(nullable = true) String grafana, @Schema(nullable = true) String temporal) {
    }

    public record PlatformView(List<Figure> figures, List<ServiceDetail> services, Alerts alerts, Links links) {
    }

    private final Asking asking;
    private final Prometheus prometheus;
    private final Services services;
    private final Links links;
    private final Map<Key, Source<Double>> figures = new EnumMap<>(Key.class);
    private final Source<List<Alert>> alerts;

    Platform(Asking asking, Prometheus prometheus, Services services, TemporalQueries temporal,
             @Value("${system.grafana:${GRAFANA_PUBLIC_URL:}}") String grafana,
             @Value("${system.temporal:${TEMPORAL_PUBLIC_URL:}}") String temporalUi) {
        this.asking = asking;
        this.prometheus = prometheus;
        this.services = services;
        this.links = new Links(address(grafana), address(temporalUi));
        for (Key key : Key.values()) {
            if (key == Key.STEPS_WAITING) {
                figures.put(key, asking.source(key.name(), () -> (double) temporal.waitingSteps()));
            } else if (prometheus.exists()) {
                figures.put(key, asking.source(key.name(), () -> prometheus.number(prometheus.query(key.query)).orElse(Double.NaN)));
            }
        }
        this.alerts = asking.source("alerts", prometheus::alerts);
    }

    private static String address(String url) {
        return url.startsWith("https://") || url.startsWith("http://") ? url : null;
    }

    public PlatformView current() {
        services.askForCopies();
        long until = asking.all(sources());
        List<Figure> measured = new ArrayList<>();
        for (Key key : Key.values()) {
            Source<Double> source = figures.get(key);
            measured.add(new Figure(key, source == null ? Measured.NOT
                    : source.read(until).map(answer -> Measured.of(answer.value(), answer.time())).orElse(Measured.SILENT)));
        }
        return new PlatformView(measured, services.details(until), alerts(until), links);
    }

    private Alerts alerts(long until) {
        if (!prometheus.exists()) {
            return new Alerts(null, Measured.State.NOT_MEASURED, List.of());
        }
        return alerts.read(until).map(answer -> new Alerts(answer.time(), Measured.state(answer.time()), answer.value()))
                .orElseGet(() -> new Alerts(null, Measured.State.NO_ANSWER, List.of()));
    }

    /** Everything is asked once at the start, without waiting for it, so that the first visitor already sees numbers. */
    @EventListener(ApplicationReadyEvent.class)
    void askEarly() {
        services.askForCopies();
        asking.all(sources());
    }

    private List<Source<?>> sources() {
        List<Source<?>> all = new ArrayList<>(figures.values());
        if (prometheus.exists()) {
            all.add(alerts);
        }
        return all;
    }
}
