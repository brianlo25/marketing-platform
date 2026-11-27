package com.example.marketing.common.trace;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Captures the current trace context as W3C headers (e.g. {@code traceparent}) so it can be carried by
 * asynchronous messages.
 */
public class TracePropagation {

    private final ObjectProvider<Tracer> tracer;
    private final ObjectProvider<Propagator> propagator;

    public TracePropagation(ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /**
     * @return propagation headers of the current span; empty when tracing is off or no span is active
     */
    public Map<String, String> currentHeaders() {
        Tracer t = tracer.getIfAvailable();
        Propagator p = propagator.getIfAvailable();
        if (t == null || p == null) {
            return Map.of();
        }
        Span span = t.currentSpan();
        if (span == null) {
            return Map.of();
        }
        Map<String, String> carrier = new LinkedHashMap<>();
        p.inject(span.context(), carrier, Map::put);
        return carrier;
    }
}
