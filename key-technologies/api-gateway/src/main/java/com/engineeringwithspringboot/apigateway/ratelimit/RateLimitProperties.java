package com.engineeringwithspringboot.apigateway.ratelimit;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Each client may make {@code capacity} requests per {@code period} (a token bucket, refilled smoothly). */
@ConfigurationProperties("ewsb.rate-limit")
public record RateLimitProperties(@DefaultValue("5") long capacity, @DefaultValue("1m") Duration period) {
}
