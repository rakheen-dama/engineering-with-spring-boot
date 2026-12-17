package com.engineeringwithspringboot.showcase.webhooks.delivery.retry;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class JitteredBackoffTest {

    private final JitteredBackoff backoff = new JitteredBackoff(Duration.ofSeconds(1), Duration.ofSeconds(30));

    @Test
    void ceilingDoublesPerFailureUpToTheCap() {
        assertThat(backoff.ceiling(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(backoff.ceiling(2)).isEqualTo(Duration.ofSeconds(2));
        assertThat(backoff.ceiling(5)).isEqualTo(Duration.ofSeconds(16));
        assertThat(backoff.ceiling(6)).isEqualTo(Duration.ofSeconds(30));
        assertThat(backoff.ceiling(200)).isEqualTo(Duration.ofSeconds(30));   // no overflow
    }

    @Test
    void delayIsSpreadBetweenZeroAndTheCeiling() {
        long min = Long.MAX_VALUE, max = 0;
        for (int i = 0; i < 2000; i++) {
            long ms = backoff.delay(4).toMillis();
            assertThat(ms).isBetween(0L, 8000L);
            min = Math.min(min, ms);
            max = Math.max(max, ms);
        }
        // Full jitter: the delays cover the window, not one point in it (lesson episode 5).
        assertThat(min).isLessThan(2000);
        assertThat(max).isGreaterThan(6000);
    }
}
