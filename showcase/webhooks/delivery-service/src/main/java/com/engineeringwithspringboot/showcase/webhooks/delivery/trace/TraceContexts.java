package com.engineeringwithspringboot.showcase.webhooks.delivery.trace;

import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.HashMap;
import java.util.Map;
import io.micrometer.tracing.Span;
import java.util.function.Function;
import org.springframework.stereotype.Component;

/**
 * Carries a trace across the deliveries table: the event's W3C {@code traceparent} (from the Kafka record) is stored
 * with each delivery, and its first attempt continues it, so one trace runs from the order request to the attempt.
 */
@Component
public class TraceContexts {

    private final Tracer tracer;
    private final Propagator propagator;

    TraceContexts(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /** The current span's {@code traceparent}, or null outside a trace. */
    public String current() {
        var context = tracer.currentTraceContext().context();
        if (context == null) {
            return null;
        }
        Map<String, String> carrier = new HashMap<>();
        propagator.inject(context, carrier, Map::put);
        return carrier.get("traceparent");
    }

    /**
     * Runs {@code work} in a new span that is a child of {@code traceparent} (a new trace if it is null). The span
     * stays inside this service: webhook requests don't carry the provider's trace context to customers. The work
     * gets the span, to say what happened on it (tags, an error).
     */
    public <T> T continueTrace(String traceparent, String name, Function<Span, T> work) {
        var carrier = traceparent == null ? Map.<String, String>of() : Map.of("traceparent", traceparent);
        var span = propagator.extract(carrier, Map::get).name(name).start();
        var scope = tracer.withSpan(span);
        try {
            return work.apply(span);
        } finally {
            scope.close();
            span.end();
        }
    }
}
