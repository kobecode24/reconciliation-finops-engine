package com.finops.worker.system;

import com.finops.worker.system.Prometheus.Sample;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/** Which services answer. What this process uses itself it asks directly, about the others it asks Prometheus. */
@Component
class Services {

    public enum Name { GATEWAY, API, WORKER, AUDIT, NOTIFICATIONS, DATABASE, KAFKA, TEMPORAL, STORAGE, MODEL }

    public enum Health { HEALTHY, UNHEALTHY, NOT_MEASURED }

    /** @param measuredAt null if it was not measured */
    public record ServiceView(Name name, Health health, @Schema(nullable = true) Instant measuredAt) {
    }

    /** @param machine and version are null if nobody measured them */
    public record Copy(String name, Health health, @Schema(nullable = true) String machine, @Schema(nullable = true) String version) {
    }

    /** @param copies empty if nobody counts them here */
    public record ServiceDetail(Name name, Health health, @Schema(nullable = true) Instant measuredAt, List<Copy> copies) {
    }

    /** The label "service" in Prometheus. */
    private static final Map<String, Name> LABELS = Map.of("api-gateway", Name.GATEWAY, "reconciliation-worker", Name.WORKER,
            "reconciliation-api", Name.API, "audit-service", Name.AUDIT, "notification-service", Name.NOTIFICATIONS);

    /** The name of the container, for what is not written by us. */
    private static final Map<String, Name> CONTAINERS = Map.of("postgres", Name.DATABASE, "kafka", Name.KAFKA,
            "temporal", Name.TEMPORAL, "minio", Name.STORAGE);

    private static final String ANSWERS = "up{job=\"finops-services\"}";
    private static final String STORAGE = "up{job=\"storage\"}";
    /** One line per container: its image, its machine, and 1 if its pod is ready. */
    private static final String PODS = """
            max by (pod, container, image_spec) (kube_pod_container_info{namespace="finops"})
            * on (pod) group_left (node) max by (pod, node) (kube_pod_info{namespace="finops"})
            * on (pod) group_left () max by (pod) (kube_pod_status_ready{namespace="finops",condition="true"})""";
    private static final String MODEL = """
            sum by (result) (increase(finops_ai_questions_total{result=~"suggested|none|unreachable"}[15m]))""";

    private final Asking asking;
    private final Prometheus prometheus;
    private final boolean isWorker;
    private final Map<Name, Source<Boolean>> direct = new LinkedHashMap<>();
    private final Source<List<Sample>> answers;
    private final Source<List<Sample>> storage;
    private final Source<List<Sample>> pods;
    private final Source<List<Sample>> model;

    Services(Asking asking, Prometheus prometheus, JdbcClient jdbc, KafkaAdmin kafka, TemporalQueries temporal,
             @Qualifier("ollama") Optional<HealthIndicator> ollama,
             @Value("${reconciliation.worker.enabled}") boolean isWorker) {
        this.asking = asking;
        this.prometheus = prometheus;
        this.isWorker = isWorker;
        direct.put(Name.DATABASE, asking.source("database", () -> answers(() -> jdbc.sql("SELECT 1").query(Integer.class).single())));
        direct.put(Name.KAFKA, asking.source("Kafka", () -> answers(kafka::clusterId)));
        direct.put(Name.TEMPORAL, asking.source("Temporal", () -> answers(temporal::check)));
        if (isWorker) { // in the cluster only the workers can reach the model
            ollama.ifPresent(health -> direct.put(Name.MODEL, asking.source("model", () -> Status.UP.equals(health.health().getStatus()))));
        }
        answers = asking.source("services", () -> prometheus.query(ANSWERS));
        storage = asking.source("storage", () -> prometheus.query(STORAGE));
        pods = asking.source("pods", () -> prometheus.query(PODS));
        model = asking.source("questions", () -> prometheus.query(MODEL));
    }

    private static boolean answers(Runnable question) {
        try {
            question.run();
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    void ask() {
        asking.all(List.copyOf(direct.values()));
        if (prometheus.exists()) {
            asking.all(List.of(answers, storage, model));
        }
    }

    void askForCopies() {
        ask();
        if (prometheus.exists()) {
            pods.ask();
        }
    }

    /** For the members of an organization: not how many copies there are, nor where. */
    List<ServiceView> healthOnly(long until) {
        return details(until, false).stream()
                .map(service -> new ServiceView(service.name(), service.health(), service.measuredAt())).toList();
    }

    List<ServiceDetail> details(long until) {
        return details(until, true);
    }

    private List<ServiceDetail> details(long until, boolean withCopies) {
        var up = prometheus.exists() ? answers.read(until) : Optional.<Source.Answer<List<Sample>>>empty();
        var running = withCopies && prometheus.exists() ? pods.read(until).map(Source.Answer::value).orElse(List.of()) : List.<Sample>of();
        List<ServiceDetail> all = new ArrayList<>();
        for (Name name : Name.values()) {
            if (LABELS.containsValue(name)) {
                own(name, up, running).ifPresent(all::add);
            } else if (direct.containsKey(name)) {
                all.add(with(copies(name, running), direct(name, until)));
            } else {
                all.add(with(copies(name, running), fromPrometheus(name, until)));
            }
        }
        return all;
    }

    private Optional<ServiceDetail> own(Name name, Optional<Source.Answer<List<Sample>>> up, List<Sample> pods) {
        if (up.isEmpty() || up.get().value().isEmpty()) {
            if (name == Name.API) {
                return Optional.empty();
            }
            // This process answers, so the worker runs, if it is one
            return Optional.of(name == Name.WORKER && isWorker ? new ServiceDetail(name, Health.HEALTHY, Instant.now(), List.of()) : unknown(name));
        }
        Map<String, Sample> byPod = new HashMap<>();
        pods.stream().filter(pod -> LABELS.containsKey(pod.label("container"))).forEach(pod -> byPod.put(pod.label("pod"), pod));
        List<Copy> copies = up.get().value().stream().filter(sample -> LABELS.get(sample.label("service")) == name)
                .map(sample -> {
                    Sample pod = byPod.get(sample.label("pod"));
                    return new Copy(sample.label("pod").isEmpty() ? sample.label("instance") : sample.label("pod"),
                            sample.value() == 1 ? Health.HEALTHY : Health.UNHEALTHY,
                            pod == null ? null : blankToNull(pod.label("node")),
                            blankToNull(pod == null ? sample.label("version") : version(pod.label("image_spec"))));
                })
                .sorted(Comparator.comparing(Copy::name)).toList();
        if (copies.isEmpty() && name == Name.API) {
            return Optional.empty(); // a small installation has no separate one, there the worker answers
        }
        // In a cluster a copy that is gone is not in the list any more. So no copy at all means that the service is away
        boolean healthy = copies.stream().anyMatch(copy -> copy.health() == Health.HEALTHY);
        return Optional.of(new ServiceDetail(name, healthy ? Health.HEALTHY : Health.UNHEALTHY, up.get().time(), copies));
    }

    private static List<Copy> copies(Name name, List<Sample> pods) {
        return pods.stream().filter(pod -> CONTAINERS.get(pod.label("container")) == name)
                .map(pod -> new Copy(pod.label("pod"), pod.value() == 1 ? Health.HEALTHY : Health.UNHEALTHY,
                        blankToNull(pod.label("node")), blankToNull(version(pod.label("image_spec")))))
                .sorted(Comparator.comparing(Copy::name)).toList();
    }

    private static ServiceDetail with(List<Copy> copies, ServiceDetail service) {
        return new ServiceDetail(service.name(), service.health(), service.measuredAt(), copies);
    }

    /** The tag of an image. Our own images have none, only the sum of their content, and its start is enough to compare. */
    static String version(String image) {
        int sum = image.indexOf("@sha256:");
        if (sum >= 0) {
            return image.substring(sum + 8, Math.min(image.length(), sum + 20));
        }
        String name = image.substring(image.lastIndexOf('/') + 1);
        return name.contains(":") ? name.substring(name.indexOf(':') + 1) : "";
    }

    private ServiceDetail direct(Name name, long until) {
        return direct.get(name).read(until)
                .map(answer -> new ServiceDetail(name, answer.value() ? Health.HEALTHY : Health.UNHEALTHY, answer.time(), List.of()))
                .orElseGet(() -> unknown(name));
    }

    private ServiceDetail fromPrometheus(Name name, long until) {
        if (!prometheus.exists()) {
            return unknown(name);
        }
        if (name == Name.STORAGE) {
            return storage.read(until).filter(answer -> !answer.value().isEmpty())
                    .map(answer -> new ServiceDetail(name, any(answer.value(), sample -> sample.value() == 1) ? Health.HEALTHY : Health.UNHEALTHY,
                            answer.time(), List.of()))
                    .orElseGet(() -> unknown(name));
        }
        // The model: nobody knows how it is if nobody has asked it anything
        return model.read(until).filter(answer -> any(answer.value(), sample -> sample.value() > 0))
                .map(answer -> new ServiceDetail(name, any(answer.value(), sample -> sample.value() > 0
                        && !sample.label("result").equals("unreachable")) ? Health.HEALTHY : Health.UNHEALTHY, answer.time(), List.of()))
                .orElseGet(() -> unknown(name));
    }

    private static boolean any(List<Sample> samples, Predicate<Sample> test) {
        return samples.stream().anyMatch(test);
    }

    private static ServiceDetail unknown(Name name) {
        return new ServiceDetail(name, Health.NOT_MEASURED, null, List.of());
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }
}
