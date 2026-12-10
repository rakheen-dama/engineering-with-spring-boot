package com.engineeringwithspringboot.apigateway.ratelimit;

import java.util.function.Function;
import org.springframework.web.servlet.function.ServerRequest;

/** Episode 5: who a request counts against, as a bucket key. Empty means "no key": the filter refuses it. */
final class Clients {

    static final String PREFIX = "rate:";

    private Clients() {
    }

    /** The caller's API key: one bucket per client. */
    static Function<ServerRequest, String> byApiKey() {
        return request -> {
            var key = request.headers().firstHeader("X-Api-Key");
            return key == null || key.isBlank() ? "" : PREFIX + key;
        };
    }

    /** The TCP peer's address. Behind a load balancer that is the load balancer, for every client. */
    static Function<ServerRequest, String> byRemoteAddress() {
        return request -> PREFIX + request.servletRequest().getRemoteAddr();
    }
}
