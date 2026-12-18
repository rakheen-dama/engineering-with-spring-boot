package com.engineeringwithspringboot.showcase.paymentsystem.gateway.web;

import com.engineeringwithspringboot.showcase.paymentsystem.gateway.support.Refused;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.support.Refused.Code;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Sessions are read and written by filters, and written as late as the moment the answer goes out, so a failure can come
 * up where no controller advice hears of it. This filter is outside all of them. Redis not answering is 503
 * {@code auth-unavailable}. A session that ended while a call of it was under way (its user signed out in another tab)
 * is 401 {@code not-signed-in}, or the answer it already had.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
class SessionStoreErrors extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(SessionStoreErrors.class);

    /** Null when the failure has nothing to do with sessions. */
    static Refused refusal(Throwable failure) {
        for (var cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof DataAccessException) {
                log.warn("Redis can't say who is calling: {}", cause.getMessage());
                return new Refused(Code.AUTH_UNAVAILABLE, "can't check who is calling now; try again");
            }
            // Spring Session has no exception of its own for this (RedisSessionRepository.save)
            if (cause instanceof IllegalStateException && "Session was invalidated".equals(cause.getMessage())) {
                return new Refused(Code.NOT_SIGNED_IN, "signed out while this call was under way");
            }
        }
        return null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } catch (ServletException | RuntimeException e) {
            var refusal = refusal(e);
            if (refusal == null) {
                throw e;
            }
            if (!response.isCommitted()) {
                Problems.write(response, refusal);
            }                                            // else only the session's last use wasn't saved
        }
    }
}
