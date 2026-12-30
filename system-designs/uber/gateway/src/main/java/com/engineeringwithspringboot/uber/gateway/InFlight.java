package com.engineeringwithspringboot.uber.gateway;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * At most {@code gateway.in-flight} requests are passed on at once; the others wait for a moment. With virtual threads
 * nothing else says how many: 500 people pressing the button in the same second were 500 open exchanges with buffers of
 * their own, and the end of a gateway with 128 MB (load-tests/uber). A waiting request is a small object.
 */
@Component
@Order(2)                            // after the body has been read: a slow sender holds no place
class InFlight extends OncePerRequestFilter {

    private static final long WAIT_SECONDS = 5;

    private final Semaphore free;

    InFlight(GatewayProperties properties) {
        this.free = new Semaphore(properties.inFlight(), true);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            if (!free.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS)) {
                response.sendError(HttpStatus.SERVICE_UNAVAILABLE.value());
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            response.sendError(HttpStatus.SERVICE_UNAVAILABLE.value());
            return;
        }
        try {
            chain.doFilter(request, response);
        } finally {
            free.release();
        }
    }
}
