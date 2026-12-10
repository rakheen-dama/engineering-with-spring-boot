package com.engineeringwithspringboot.apidesign.ratelimit;

import com.engineeringwithspringboot.apidesign.security.Caller;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Runs after authentication, so it knows the caller. Over the limit: {@code 429 Too Many Requests} with
 * {@code Retry-After} (seconds until a token is back), written in the API's error format by {@code onLimited}.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    public interface OnLimited {
        void write(HttpServletRequest request, HttpServletResponse response, long retryAfterSeconds) throws IOException;
    }

    private final Map<String, Limiter> limiters;
    private final RateLimits buckets;
    private final RateLimitProperties limits;
    private final OnLimited onLimited;
    private final boolean clientSelects;

    /**
     * @param clientSelects the demo knob: when true, {@code ?limiter=} picks the limiter and its absence means no
     *                      limit (so other episodes' tests never meet a 429); when false, {@code per-caller} always
     */
    public RateLimitFilter(Map<String, Limiter> limiters, RateLimits buckets, RateLimitProperties limits,
                           OnLimited onLimited, boolean clientSelects) {
        this.limiters = limiters;
        this.buckets = buckets;
        this.limits = limits;
        this.onLimited = onLimited;
        this.clientSelects = clientSelects;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var name = clientSelects ? request.getParameter(Limiter.PARAMETER) : "per-caller";
        var limiter = name == null ? null : limiters.get(name);
        if (limiter != null) {
            var probe = buckets.take(name, limiter.limitFor(request, Caller.current(), limits));
            response.setHeader("X-RateLimit-Remaining", Long.toString(probe.getRemainingTokens()));
            if (!probe.isConsumed()) {
                long seconds = Math.max(1, TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill()) + 1);
                onLimited.write(request, response, seconds);
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
