package com.engineeringwithspringboot.webhooks.delivery.retry;

import com.engineeringwithspringboot.webhooks.delivery.DeliveryProperties;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 5. Capped exponential backoff, no jitter. Attempts survive a long outage now, but deliveries that failed
 * together are retried together: every retry wave hits the endpoint at the same moment, as the first failure did.
 */
@Component
@ConditionalOnProperty(name = "delivery.retry", havingValue = "backoff")
class BackoffRetry implements RetryPolicy {

    private final DeliveryProperties properties;

    BackoffRetry(DeliveryProperties properties) {
        this.properties = properties;
    }

    @Override
    public Duration delay(int failedAttempts) {
        return Backoff.ceiling(properties.retryBase(), properties.retryCap(), failedAttempts);
    }
}
