package com.engineeringwithspringboot.paymentsystem.webhooks;

import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * Continues a payment's trace from the {@code traceparent} its row carried through the change stream, so a webhook
 * delivered later (after retries, maybe hours) shows up in the same trace as the charge that caused it.
 */
@Component
public class TraceContexts {

    private final Tracer tracer;
    private final Propagator propagator;

    TraceContexts(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /** Runs {@code work} in a new span that is a child of {@code traceparent} (a new trace if it is null). */
    public <T> T continueTrace(String traceparent, String name, Supplier<T> work) {
        var carrier = traceparent == null ? Map.<String, String>of() : Map.of("traceparent", traceparent);
        var span = propagator.extract(carrier, Map::get).name(name).start();
        try (var scope = tracer.withSpan(span)) {
            return work.get();
        } finally {
            span.end();
        }
    }
}
