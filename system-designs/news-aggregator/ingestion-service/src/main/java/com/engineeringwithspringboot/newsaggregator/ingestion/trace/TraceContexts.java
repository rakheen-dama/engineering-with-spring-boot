package com.engineeringwithspringboot.newsaggregator.ingestion.trace;

import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import org.springframework.stereotype.Component;

/**
 * Carries a trace across the outbox: the poll's or push's W3C {@code traceparent} is stored with the row, and the relay
 * sends the row inside a span that continues it, so one trace runs from discovery to the reader's feed.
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
     * {@code work} with the current span restored on whatever thread runs it (a fetch on its own thread, Egress):
     * without it the request would start a trace of its own.
     */
    public <T> Callable<T> wrap(Callable<T> work) {
        var span = tracer.currentSpan();
        if (span == null) {
            return work;
        }
        return () -> {
            try (var scope = tracer.withSpan(span)) {
                return work.call();
            }
        };
    }

    /** Runs {@code work} in a new span that is a child of {@code traceparent} (a new trace if it is null). */
    public void continueTrace(String traceparent, String name, Runnable work) {
        var carrier = traceparent == null ? Map.<String, String>of() : Map.of("traceparent", traceparent);
        var span = propagator.extract(carrier, Map::get).name(name).start();
        var scope = tracer.withSpan(span);
        try {
            work.run();
        } finally {
            scope.close();
            span.end();
        }
    }
}
