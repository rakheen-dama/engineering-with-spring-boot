package com.engineeringwithspringboot.webhooks.delivery.retry;

import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 5. Retry at once. A blip is covered, but an endpoint that is down for a minute burns every attempt in
 * milliseconds: the delivery is dead long before the endpoint is back, and the retries pile on while it struggles.
 */
@Component
@ConditionalOnProperty(name = "delivery.retry", havingValue = "immediate")
class ImmediateRetry implements RetryPolicy {

    @Override
    public Duration delay(int failedAttempts) {
        return Duration.ZERO;
    }
}
