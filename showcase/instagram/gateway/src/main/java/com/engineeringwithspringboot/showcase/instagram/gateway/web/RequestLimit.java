package com.engineeringwithspringboot.showcase.instagram.gateway.web;

import com.engineeringwithspringboot.showcase.instagram.gateway.support.Refused.Code;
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
 * Bounds the requests this service works on at once ({@code api.max-concurrent-requests}). Virtual threads don't: when
 * something behind it is slow or gone, the waiting requests would pile up until the heap is full. One too many is
 * refused at once with 503 {@code busy}, before its body is read, a trace is started or anything is written down, so it
 * can be sent again. The actuator has a port of its own and isn't counted.
 *
 * <p>Files have places of their own beside the API's ({@code api.max-requests-for-files}), the page, its assets and Swagger UI
 * each: whoever asks for large ones and doesn't read them holds a place for 5 s each time, and shuts out nobody who wants
 * something else.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RequestLimit extends OncePerRequestFilter {

    private final Semaphore api;
    private final Semaphore page;
    private final Semaphore assets;
    private final Semaphore swaggerUi;
    private final Counter refused;
    private volatile boolean open;

    RequestLimit(@Value("${api.max-concurrent-requests}") int api, @Value("${api.max-requests-for-files.page}") int page,
                 @Value("${api.max-requests-for-files.assets}") int assets,
                 @Value("${api.max-requests-for-files.swagger-ui}") int swaggerUi, MeterRegistry meters) {
        this.api = new Semaphore(api);
        this.page = new Semaphore(page);
        this.assets = new Semaphore(assets);
        this.swaggerUi = new Semaphore(swaggerUi);
        this.refused = Counter.builder("api.requests.refused").description("503 busy: too many requests at once")
                .register(meters);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var free = placesFor(request.getRequestURI());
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

    /** By the first segment as it was sent: where it could be read in two ways, {@link PlainPaths} refuses the request. */
    private Semaphore placesFor(String path) {
        var segments = path.split("/", 3);
        return switch (segments.length > 1 ? segments[1] : "") {
            case "api" -> api;
            case "assets" -> assets;
            case "swagger-ui", "swagger-ui.html", "webjars" -> swaggerUi;
            default -> page;
        };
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
