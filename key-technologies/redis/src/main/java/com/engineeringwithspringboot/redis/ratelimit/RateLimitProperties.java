package com.engineeringwithspringboot.redis.ratelimit;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** At most {@code limit} requests per client per {@code window}. */
@ConfigurationProperties("ewsb.rate-limit")
public record RateLimitProperties(int limit, Duration window) {

    public RateLimitProperties {
        if (limit < 1) throw new IllegalArgumentException("ewsb.rate-limit.limit must be at least 1, was " + limit);
        if (window == null || window.toMillis() < 1) {
            throw new IllegalArgumentException("ewsb.rate-limit.window must be at least 1ms, was " + window);
        }
    }
}
