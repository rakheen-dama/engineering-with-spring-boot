package com.engineeringwithspringboot.showcase.webhooks.delivery.retry;

import com.engineeringwithspringboot.showcase.webhooks.delivery.DeliveryProperties;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Capped exponential backoff with full jitter (lesson episode 5): the delay after the n-th failed attempt is random
 * between zero and min(cap, base x 2^(n-1)) (AWS Builders' Library, "Timeouts, retries and backoff with jitter").
 * Deliveries that failed together spread out over the whole window instead of returning as one wave. After
 * {@code max-attempts} the delivery is dead whatever this says.
 */
@Component
public class JitteredBackoff {

    private final Duration base;
    private final Duration cap;

    @Autowired
    JitteredBackoff(DeliveryProperties properties) {
        this(properties.retryBase(), properties.retryCap());
    }

    public JitteredBackoff(Duration base, Duration cap) {
        this.base = base;
        this.cap = cap;
    }

    public Duration delay(int failedAttempts) {
        var ceiling = ceiling(failedAttempts);
        return Duration.ofMillis(ThreadLocalRandom.current().nextLong(ceiling.toMillis() + 1));
    }

    /** The longest delay after {@code failedAttempts} failures: base, 2 x base, 4 x base, ... never more than cap. */
    public Duration ceiling(int failedAttempts) {
        int doublings = Math.min(Math.max(failedAttempts - 1, 0), 30);
        long millis = base.toMillis() << doublings;
        return millis <= 0 || millis > cap.toMillis() ? cap : Duration.ofMillis(millis);
    }
}
