package com.engineeringwithspringboot.paymentsystem.reconciliation;

import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * Continues a charge's trace from the {@code traceparent} its transaction row carried through the change stream, so
 * an inquiry minutes later shows up in the same trace as the charge that left the outcome unknown.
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
