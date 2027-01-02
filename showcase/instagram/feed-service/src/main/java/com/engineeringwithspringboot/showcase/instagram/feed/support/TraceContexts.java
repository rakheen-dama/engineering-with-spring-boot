package com.engineeringwithspringboot.showcase.instagram.feed.support;

import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Carries a trace across the queues: the W3C {@code traceparent} travels with the message, and whoever takes it up continues the trace. */
@Component
public class TraceContexts {

    private final Tracer tracer;
    private final Propagator propagator;

    TraceContexts(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /** The current span's {@code traceparent}, or null outside a trace. */
    private String current() {
        var context = tracer.currentTraceContext().context();
        if (context == null) {
            return null;
        }
        Map<String, String> carrier = new HashMap<>();
        propagator.inject(context, carrier, Map::put);
        return carrier.get("traceparent");
    }

    /** The same as a message's attribute, or none. */
    public Map<String, String> carried() {
        var current = current();
        return current == null ? Map.of() : Map.of("traceparent", current);
    }

    /** Runs {@code work} in a span that continues this {@code traceparent}, or begins a trace if it is null. */
    public void continueTrace(String traceparent, String name, Runnable work) {
        var carrier = traceparent == null ? Map.<String, String>of() : Map.of("traceparent", traceparent);
        var span = propagator.extract(carrier, Map::get).name(name).start();
        try (var _ = tracer.withSpan(span)) {
            work.run();
        } catch (RuntimeException e) {
            span.error(e);
            throw e;
        } finally {
            span.end();
        }
    }
}
