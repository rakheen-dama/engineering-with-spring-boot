package com.engineeringwithspringboot.apidesign.ratelimit;

import com.engineeringwithspringboot.apidesign.security.Caller;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

/**
 * ❌ One budget per IP address. Everyone behind one office NAT, mobile carrier or proxy shares it: twenty
 * well-behaved colleagues are refused together, and one noisy one takes the budget from all of them.
 */
@Component("per-ip")
class PerIp implements Limiter {

    @Override
    public Limit limitFor(HttpServletRequest request, Caller caller, RateLimitProperties limits) {
        return new Limit("ip:" + request.getRemoteAddr(), limits.perMinute());
    }
}
