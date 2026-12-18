package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.WebhooksProperties;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * How long to wait after the n-th failed attempt: random between half and all of base × 2^(n-1), never more than the
 * cap. Doubling gives a broken shop room; the random half keeps deliveries that failed together from coming back
 * together.
 */
@Component
class Backoff {

    private final Duration base;
    private final Duration cap;

    @Autowired
    Backoff(WebhooksProperties properties) {
        this(properties.retryBase(), properties.retryCap());
    }

    Backoff(Duration base, Duration cap) {
        this.base = base;
        this.cap = cap;
    }

    Duration after(int failedAttempts) {
        long longest = cap.toMillis();
        int doublings = failedAttempts - 1;
        if (doublings < 30 && base.toMillis() << doublings < longest) {
            longest = base.toMillis() << doublings;
        }
        return Duration.ofMillis(ThreadLocalRandom.current().nextLong(longest / 2, longest + 1));
    }
}
