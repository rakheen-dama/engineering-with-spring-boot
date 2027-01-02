package com.engineeringwithspringboot.showcase.instagram.post.support;

import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.HashMap;
import org.springframework.stereotype.Component;

/** The stream and the queues carry no trace by themselves: the post's row keeps it, and whoever takes the post up goes on with it. */
@Component
public class Traces {

    private final Tracer tracer;
    private final Propagator propagator;

    Traces(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /** The current span as a W3C {@code traceparent}, or null outside a trace. */
    public String current() {
        var context = tracer.currentTraceContext().context();
        if (context == null) {
            return null;
        }
        var carrier = new HashMap<String, String>();
        propagator.inject(context, carrier, HashMap::put);
        return carrier.get("traceparent");
    }
}
