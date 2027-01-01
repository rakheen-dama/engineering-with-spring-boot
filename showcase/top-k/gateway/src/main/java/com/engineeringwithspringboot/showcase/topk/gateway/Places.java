package com.engineeringwithspringboot.showcase.topk.gateway;

import com.engineeringwithspringboot.showcase.topk.gateway.support.Refused;
import com.engineeringwithspringboot.showcase.topk.gateway.support.Refused.Code;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.function.ServerRequest;

/**
 * How many requests at once each service gets (contracts/README.md, "Requests at once"), counted apart: a burst of desks, or
 * a service that has stopped answering, can't blank the board. One too many is 503 {@code busy} before its body is read, and
 * the service never hears of it. A place comes back when the answer is through, not when it begins.
 */
@Component
class Places extends OncePerRequestFilter {

    private static final String GIVE_BACK = Places.class.getName() + ".giveBack";

    private final Map<String, Semaphore> free;

    Places(@Value("${api.max-concurrent-handing-in}") int handingIn, @Value("${api.max-concurrent-reading}") int reading,
           @Value("${api.max-concurrent-demo}") int demo) {
        this.free = Map.of(Routes.INGEST, new Semaphore(handingIn), Routes.TITLES, new Semaphore(reading),
                GatewayProperties.DESKS, new Semaphore(demo));
    }

    /** A route's step before it forwards anything. */
    Function<ServerRequest, ServerRequest> takeOne(String service) {
        var places = free.get(service);
        return request -> {
            if (!places.tryAcquire()) {
                throw new Refused(Code.BUSY).with("service", service);
            }
            request.servletRequest().setAttribute(GIVE_BACK, (Runnable) places::release);
            return request;
        };
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } finally {
            ExchangeDeadline.giveUp(request);                  // docs that make no sense, say: nobody has read them to the end
            if (request.getAttribute(GIVE_BACK) instanceof Runnable giveBack) {
                giveBack.run();
            }
        }
    }
}
