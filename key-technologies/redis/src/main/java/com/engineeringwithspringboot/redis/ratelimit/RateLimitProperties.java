package com.engineeringwithspringboot.redis.ratelimit;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** At most {@code limit} requests per client per {@code window}. */
@ConfigurationProperties("ewsb.rate-limit")
public record RateLimitProperties(int limit, Duration window) {
}
