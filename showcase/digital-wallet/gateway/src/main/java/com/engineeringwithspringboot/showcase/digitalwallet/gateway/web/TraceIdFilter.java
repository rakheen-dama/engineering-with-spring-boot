package com.engineeringwithspringboot.showcase.digitalwallet.gateway.web;

import io.micrometer.tracing.Tracer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.filter.ServerHttpObservationFilter;

/**
 * Adds {@code X-Trace-Id} to every response: the id of the trace this request started, so the UI's "Behind the
 * scenes" panel can link each call to Jaeger, and marks the trace of a 5xx as failed. Runs just after the observation filter that starts the span.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
class TraceIdFilter extends OncePerRequestFilter {

    static final String HEADER = "X-Trace-Id";

    private final Tracer tracer;

    TraceIdFilter(Tracer tracer) {
        this.tracer = tracer;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var span = tracer.currentSpan();
        if (span != null) {
            response.setHeader(HEADER, span.context().traceId());
        }
        chain.doFilter(request, response);
        if (response.getStatus() >= 500) {
            failed(request, response.getStatus());
        }
    }

    /** An answer with a 5xx is an ordinary one to the tracing. A search for errors should find it all the same. */
    private void failed(HttpServletRequest request, int status) {
        var context = ServerHttpObservationFilter.findObservationContext(request).orElse(null);
        var span = tracer.currentSpan();
        if (context != null && context.getError() == null && span != null) {
            var error = new RuntimeException("answered " + status, null, false, false) { };
            context.setError(error);
            span.error(error);
        }
    }
}
