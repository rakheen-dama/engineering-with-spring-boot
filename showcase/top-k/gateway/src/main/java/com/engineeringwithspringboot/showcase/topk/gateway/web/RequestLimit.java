package com.engineeringwithspringboot.showcase.topk.gateway.web;

import com.engineeringwithspringboot.showcase.topk.gateway.support.Refused.Code;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Bounds the requests this service works on at once ({@code api.max-concurrent-requests}), whatever they are for; what each
 * service gets of them is {@code Places}. Virtual threads don't: requests would pile up until the heap is full. One too many
 * is refused with 503 {@code busy} before its body is read. The actuator has a port of its own and isn't counted.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 4)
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
        response.setHeader("Retry-After", "1");
        Problems.write(response, Code.BUSY);
    }
}
