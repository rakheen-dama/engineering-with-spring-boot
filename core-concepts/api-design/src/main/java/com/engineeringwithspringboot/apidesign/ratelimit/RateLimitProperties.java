package com.engineeringwithspringboot.apidesign.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Requests per minute: for any endpoint, and for creating bookings (the endpoint scalpers hammer). */
@ConfigurationProperties("ewsb.rate-limit")
public record RateLimitProperties(@DefaultValue("20") long perMinute, @DefaultValue("3") long bookingsPerMinute) {
}
