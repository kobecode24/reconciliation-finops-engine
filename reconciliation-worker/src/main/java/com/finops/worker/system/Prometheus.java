package com.finops.worker.system;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;

/** Asks Prometheus. In small installations there is none, then {@link #exists} is false. */
@Component
class Prometheus {

    private final String url;
    private final RestClient http;

    Prometheus(@Value("${system.prometheus:${PROMETHEUS_URL:}}") String url) {
        this.url = url;
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build());
        requests.setReadTimeout(Duration.ofSeconds(3));
        this.http = RestClient.builder().requestFactory(requests).build();
    }

    record Sample(Map<String, String> labels, double value) {
        String label(String name) {
            return labels.getOrDefault(name, "");
        }
    }

    /** @param runbook null if the alert names none */
    record Alert(String name, String severity, String summary, String state, Instant since, String runbook) {
    }

    boolean exists() {
        return !url.isBlank();
    }

    List<Sample> query(String expression) {
        // As a variable, because the braces of PromQL would be read as variables of the address
        JsonNode data = get("/api/v1/query?query={expression}", Map.of("expression", expression));
        List<Sample> samples = new ArrayList<>();
        for (JsonNode result : data.path("result")) {
            Map<String, String> labels = new HashMap<>();
            result.path("metric").properties().forEach(label -> labels.put(label.getKey(), label.getValue().asString()));
            samples.add(new Sample(labels, number(result.path("value").path(1).asString())));
        }
        return samples;
    }

    /** One number. Empty if Prometheus knows nothing about it, which is not the same as zero. */
    OptionalDouble number(List<Sample> samples) {
        return samples.stream().mapToDouble(Sample::value).filter(Double::isFinite).findFirst();
    }

    List<Alert> alerts() {
        List<Alert> alerts = new ArrayList<>();
        for (JsonNode alert : get("/api/v1/alerts", Map.of()).path("alerts")) {
            JsonNode labels = alert.path("labels");
            JsonNode notes = alert.path("annotations");
            alerts.add(new Alert(labels.path("alertname").asString(), labels.path("severity").asString(""),
                    notes.path("summary").asString(""), alert.path("state").asString(),
                    Instant.parse(alert.path("activeAt").asString()), https(notes.path("runbook_url").asString(""))));
        }
        return alerts;
    }

    private JsonNode get(String path, Map<String, String> values) {
        JsonNode answer = http.get().uri(url + path, values).retrieve().body(JsonNode.class);
        if (answer == null || !"success".equals(answer.path("status").asString(""))) {
            throw new IllegalStateException("Prometheus refused the question");
        }
        return answer.path("data");
    }

    private static double number(String text) {
        return switch (text) {
            case "+Inf" -> Double.POSITIVE_INFINITY;
            case "-Inf" -> Double.NEGATIVE_INFINITY;
            default -> Double.parseDouble(text); // also NaN
        };
    }

    /** It becomes a link in the browser. */
    static String https(String address) {
        return address.startsWith("https://") ? address : null;
    }
}
