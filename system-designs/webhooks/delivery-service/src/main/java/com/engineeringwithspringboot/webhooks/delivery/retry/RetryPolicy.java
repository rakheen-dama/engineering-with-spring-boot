package com.engineeringwithspringboot.webhooks.delivery.retry;

import java.time.Duration;

/**
 * Episode 5: how long to wait before the next attempt, after {@code failedAttempts} failures.
 * {@code delivery.retry}: {@code immediate} ❌, {@code backoff} ❌ (no jitter), {@code backoff-jitter}.
 * After {@code max-attempts} the delivery is dead whatever the policy says.
 */
public interface RetryPolicy {

    Duration delay(int failedAttempts);
}
