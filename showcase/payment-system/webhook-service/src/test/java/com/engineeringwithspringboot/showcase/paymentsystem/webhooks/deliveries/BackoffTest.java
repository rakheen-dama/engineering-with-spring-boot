package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class BackoffTest {

    @Test
    void waitsBetweenHalfAndAllOfADoublingDelayUpToTheCap() {
        var backoff = new Backoff(Duration.ofSeconds(5), Duration.ofHours(1));
        long[] longest = {5, 10, 20, 40, 80, 160, 320, 640, 1280, 2560, 3600, 3600};
        for (int failed = 1; failed <= longest.length; failed++) {
            for (int i = 0; i < 200; i++) {
                assertThat(backoff.after(failed)).isBetween(Duration.ofMillis(longest[failed - 1] * 500),
                        Duration.ofSeconds(longest[failed - 1]));
            }
        }
        assertThat(backoff.after(1000)).isLessThanOrEqualTo(Duration.ofHours(1));
    }
}
