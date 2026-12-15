package com.engineeringwithspringboot.webhooks.delivery.retry;

import java.time.Duration;

/** Capped exponential backoff: base, 2 x base, 4 x base, ... never more than cap. */
final class Backoff {

    private Backoff() {
    }

    static Duration ceiling(Duration base, Duration cap, int failedAttempts) {
        int doublings = Math.min(Math.max(failedAttempts - 1, 0), 30);
        long millis = base.toMillis() << doublings;
        return millis <= 0 || millis > cap.toMillis() ? cap : Duration.ofMillis(millis);
    }
}
