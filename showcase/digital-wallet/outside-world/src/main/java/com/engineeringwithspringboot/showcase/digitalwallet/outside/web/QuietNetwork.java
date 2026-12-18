package com.engineeringwithspringboot.showcase.digitalwallet.outside.web;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.OutsideProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.faults.Faults;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Refused.Code;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.filter.ServerHttpObservationFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

/**
 * Quiet: the network does what it is asked, and then nobody hears about it. Whatever the answer under {@code /v1} would
 * have been, a refusal included, it is kept back, the caller waits, and after 10 s the call ends with 504. By then the work
 * is done and committed, and no database connection is held.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class QuietNetwork extends OncePerRequestFilter {

    private final Faults faults;
    private final Duration hold;
    private final Semaphore places;

    QuietNetwork(Faults faults, OutsideProperties properties) {
        this.faults = faults;
        this.hold = properties.network().quietHold();
        this.places = new Semaphore(properties.network().quietHolds());
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/v1/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var kept = new ContentCachingResponseWrapper(response);
        chain.doFilter(request, kept);
        if (!quiet()) {
            kept.copyBodyToResponse();
            return;
        }
        waitInVain();
        kept.reset();
        var silence = new Refused(Code.NETWORK_QUIET, "the network gave no answer");
        ServerHttpObservationFilter.findObservationContext(request).ifPresent(context -> context.setError(silence));
        response.setStatus(silence.code().status().value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + silence.code().title() + "\",\"status\":"
                + silence.code().status().value() + ",\"detail\":\"" + silence.getMessage() + "\",\"code\":\""
                + silence.code().key() + "\"}");
    }

    private boolean quiet() {
        try {
            return faults.quiet();
        } catch (DataAccessException e) {
            return false;                                        // the answer is a 503 then, and says so
        }
    }

    /** So many at once; one more hears at once that there is no answer, so that the controls always find a place. */
    private void waitInVain() {
        if (!places.tryAcquire()) {
            return;
        }
        try {
            Thread.sleep(hold);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            places.release();
        }
    }
}
