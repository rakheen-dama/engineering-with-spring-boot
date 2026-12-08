package com.engineeringwithspringboot.redis.jobs;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code minIdle}: how long an entry may sit delivered-but-unacknowledged before another worker takes it. */
@ConfigurationProperties("ewsb.jobs")
public record JobProperties(Duration minIdle) {
}
