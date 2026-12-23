package com.finops.worker.service;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/** Keeps a trace alive while its event waits in the outbox. */
@Component
@RequiredArgsConstructor
class TraceContext {

    private static final String HEADER = "traceparent";

    private final Tracer tracer;
    private final Propagator propagator;

    /** @return the current span as a W3C header, or null outside of a trace */
    String current() {
        Span span = tracer.currentSpan();
        if (span == null) {
            return null;
        }
        Map<String, String> headers = new HashMap<>();
        propagator.inject(span.context(), headers, Map::put);
        return headers.get(HEADER);
    }

    String traceId() {
        Span span = tracer.currentSpan();
        return span == null ? null : span.context().traceId();
    }

    /** Does the work as a part of the given trace. */
    <T> T resume(String traceParent, String name, Supplier<T> work) {
        if (traceParent == null) {
            return work.get();
        }
        Span span = propagator.extract(Map.of(HEADER, traceParent), Map::get).name(name).start();
        try (Tracer.SpanInScope scope = tracer.withSpan(span)) {
            return work.get();
        } finally {
            span.end();
        }
    }
}
