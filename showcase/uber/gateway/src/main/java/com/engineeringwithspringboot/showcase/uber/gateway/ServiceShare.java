package com.engineeringwithspringboot.showcase.uber.gateway;

import com.engineeringwithspringboot.showcase.uber.gateway.support.Refused;
import com.engineeringwithspringboot.showcase.uber.gateway.support.Refused.Code;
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
 * stopped answering holds each of its callers for 5 s and more; without a share of its own it would soon hold every place there is
 * ({@code RequestLimit}), and callers of the others would be refused. One too many is 503 {@code busy}, and the service
 * never hears of it. Requests with a body get four fifths of the places at most, so that phones that stop in the middle of sending
 * one leave room for everybody else. A place comes back when the answer is through, not when it begins, and so does the connection.
 */
@Component
class ServiceShare extends OncePerRequestFilter {

    private static final String GIVE_BACK = ServiceShare.class.getName() + ".giveBack";

    private final Map<String, Places> free = new ConcurrentHashMap<>();
    private final int share;

    ServiceShare(@Value("${api.max-requests-per-service}") int share) {
        this.share = share;
    }

    /** A route's step before it forwards anything. */
    Function<ServerRequest, ServerRequest> of(String service) {
        var places = free.computeIfAbsent(service, s -> new Places(new Semaphore(share), new Semaphore(share * 4 / 5)));
        return request -> {
            var held = new Held(places, request.servletRequest().getContentLengthLong() > 0);
            if (!held.taken()) {
                throw new Refused(Code.BUSY).with("service", service);
            }
            whenOver(request.servletRequest(), held::giveBack);
            return request;
        };
    }

    /** What to do when this request is through, however it ends. */
    static void whenOver(HttpServletRequest request, Runnable giveBack) {
        request.setAttribute(GIVE_BACK, giveBack);
    }

    /** @param withABody how many of them requests with a body may hold: theirs can take long */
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
            if (request.getAttribute(GIVE_BACK) instanceof Runnable giveBack) {
                giveBack.run();
            }
        }
    }
}
