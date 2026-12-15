package com.engineeringwithspringboot.webhooks.delivery.retry;

import com.engineeringwithspringboot.webhooks.delivery.DeliveryProperties;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 5. Capped exponential backoff with full jitter: a random delay between zero and the backoff ceiling
 * (AWS Builders' Library, "Timeouts, retries and backoff with jitter"). Deliveries that failed together spread
 * out over the whole window instead of returning as one wave.
 */
@Component
@ConditionalOnProperty(name = "delivery.retry", havingValue = "backoff-jitter", matchIfMissing = true)
class BackoffJitterRetry implements RetryPolicy {

    private final DeliveryProperties properties;

    BackoffJitterRetry(DeliveryProperties properties) {
        this.properties = properties;
    }

    @Override
    public Duration delay(int failedAttempts) {
        var ceiling = Backoff.ceiling(properties.retryBase(), properties.retryCap(), failedAttempts);
        return Duration.ofMillis(ThreadLocalRandom.current().nextLong(ceiling.toMillis() + 1));
    }
}
