package com.engineeringwithspringboot.showcase.strava.gateway;

import com.engineeringwithspringboot.showcase.strava.gateway.support.Refused;
import com.engineeringwithspringboot.showcase.strava.gateway.support.Refused.Code;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.function.ServerRequest;

/**
 * How many of the gateway's places one service may hold at once ({@code api.max-requests-per-service}). One that has
 * stopped answering holds each of its callers for 5 s and more; without a share of its own it would soon hold every place there is
 * ({@code RequestLimit}), and callers of the others would be refused. One too many is 503 {@code busy}, and the service
 * never hears of it. Requests with a body, and those for a route, get half of the places at most: they can take long (a route of
 * 50,000 points is 1.7 MB), so phones that stop sending or reading in the middle of one leave room for everybody else. A place comes back when the answer is through, not when it begins, and so does the connection.
 */
@Component
class ServiceShare extends OncePerRequestFilter {

    private static final String HELD = ServiceShare.class.getName() + ".held";

    private static final Pattern ROUTE = Pattern.compile("/api/athletes/[^/]+/activities/[^/]+/route");

    private final Map<String, Places> free = new ConcurrentHashMap<>();
    private final int share;

    ServiceShare(@Value("${api.max-requests-per-service}") int share) {
        this.share = share;
    }

    /** A route's step before it forwards anything. */
    Function<ServerRequest, ServerRequest> of(String service) {
        var places = free.computeIfAbsent(service, s -> new Places(new Semaphore(share), new Semaphore(share / 2)));
        return request -> {
            var held = new Held(places, request.servletRequest().getContentLengthLong() > 0 || ROUTE.matcher(request.path()).matches());
            if (!held.taken()) {
                throw new Refused(Code.BUSY).with("service", service);
            }
            request.servletRequest().setAttribute(HELD, held);
            return request;
        };
    }

    /** @param withABody how many of them requests with a body or for a route may hold: theirs can take long */
    private record Places(Semaphore all, Semaphore withABody) {
    }

    private record Held(Places places, boolean body) {

        boolean taken() {
            if (body && !places.withABody.tryAcquire()) {
                return false;
            }
            if (places.all.tryAcquire()) {
                return true;
            }
            if (body) {
                places.withABody.release();
            }
            return false;
        }

        void giveBack() {
            places.all.release();
            if (body) {
                places.withABody.release();
            }
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } finally {
            ExchangeDeadline.giveUp(request);                  // docs that make no sense, say: nobody has read them to the end
            if (request.getAttribute(HELD) instanceof Held held) {
                held.giveBack();
            }
        }
    }
}
