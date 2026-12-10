package com.engineeringwithspringboot.apidesign.ratelimit;

import com.engineeringwithspringboot.apidesign.security.Caller;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

/**
 * One budget per authenticated caller (user or API key), by IP only for anonymous requests, and a tighter,
 * separate budget for creating bookings.
 */
@Component("per-caller")
class PerCaller implements Limiter {

    @Override
    public Limit limitFor(HttpServletRequest request, Caller caller, RateLimitProperties limits) {
        if (caller.anonymous()) return new Limit("ip:" + request.getRemoteAddr(), limits.perMinute());
        if (request.getMethod().equals("POST") && request.getServletPath().matches("/events/\\d+/bookings")) {
            return new Limit("caller:" + caller.name() + ":bookings", limits.bookingsPerMinute());
        }
        return new Limit("caller:" + caller.name(), limits.perMinute());
    }
}
