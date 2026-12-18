package com.engineeringwithspringboot.showcase.digitalwallet.gateway.web;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Bounds the requests this service works on at once ({@code api.max-concurrent-requests}). Virtual threads don't: when
 * something behind it is slow or gone, the waiting requests would pile up until the heap is full. One too many is
 * refused at once with 503 {@code busy}, before its body is read, a trace is started or anything is written down, so it
 * can be sent again. The actuator has a port of its own and isn't counted.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RequestLimit extends OncePerRequestFilter {

    private final Semaphore free;
    private final Counter refused;
    private volatile boolean open;

    RequestLimit(@Value("${api.max-concurrent-requests}") int limit, MeterRegistry meters) {
        this.free = new Semaphore(limit);
        this.refused = Counter.builder("api.requests.refused").description("503 busy: too many requests at once")
                .register(meters);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!open || !free.tryAcquire()) {
            refused.increment();
            refuse(response);
            return;
        }
        try {
            chain.doFilter(request, response);
        } finally {
            free.release();
        }
    }

    /** The port is open a moment before the routes can forward anything. */
    @EventListener(ApplicationStartedEvent.class)
    void open() {
        open = true;
    }

    private static void refuse(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
        response.setHeader("Retry-After", "1");
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"Service Unavailable\",\"status\":503,"
                + "\"detail\":\"too many requests at once; try again in a moment\",\"code\":\"busy\"}");
    }
}
