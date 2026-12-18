package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

import com.engineeringwithspringboot.showcase.digitalwallet.gateway.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.gateway.support.Refused.Code;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.function.ServerRequest;

/**
 * How many of the gateway's places one service may hold at once ({@code api.max-requests-per-service}). One that has
 * stopped answering holds each of its callers for 25 s; without a share of its own it would soon hold every place there is
 * ({@code RequestLimit}), and callers of the others would be refused. One too many is 503 {@code busy}, and the service
 * never hears of it. A place comes back when the answer is through, not when it begins.
 */
@Component
class ServiceShare extends OncePerRequestFilter {

    private static final String HELD = ServiceShare.class.getName() + ".held";

    private final Map<String, Semaphore> free = new ConcurrentHashMap<>();
    private final int share;

    ServiceShare(@Value("${api.max-requests-per-service}") int share) {
        this.share = share;
    }

    /** A route's step before it forwards anything. */
    Function<ServerRequest, ServerRequest> of(String service) {
        var places = free.computeIfAbsent(service, s -> new Semaphore(share));
        return request -> {
            if (!places.tryAcquire()) {
                throw new Refused(Code.BUSY, service + " has too many requests at once; try again in a moment")
                        .with("service", service);
            }
            request.servletRequest().setAttribute(HELD, places);
            return request;
        };
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } finally {
            if (request.getAttribute(HELD) instanceof Semaphore places) {
                places.release();
            }
        }
    }
}
