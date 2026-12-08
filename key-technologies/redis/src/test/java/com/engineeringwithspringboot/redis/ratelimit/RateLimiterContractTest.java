package com.engineeringwithspringboot.redis.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.redis.Race;
import com.engineeringwithspringboot.redis.RedisIntegrationTest;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Tests run with a limit of 5 per 1 s window (see {@code @RedisIntegrationTest}). */
@RedisIntegrationTest
public abstract class RateLimiterContractTest {

    @Autowired Map<String, RateLimiter> strategies;
    @Autowired RateLimitProperties properties;
    @Autowired RedisCommands<String, String> redis;

    protected abstract String strategy();

    RateLimiter limiter() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void clean() {
        redis.flushall();
    }

    @Test
    void allowsExactlyTheLimitInOneWindow() throws Exception {
        var allowed = new AtomicInteger();
        Race.run(properties.limit() * 2, request -> {
            if (limiter().tryAcquire("alice").allowed()) allowed.incrementAndGet();
        });
        assertThat(allowed).hasValue(properties.limit());
    }

    @Test
    void refusedRetriesDoNotMoveTheWindowsEnd() {
        var key = limiter().key("alice");
        for (int i = 0; i <= properties.limit(); i++) limiter().tryAcquire("alice"); // the last one is refused
        long first = redis.pttl(key);
        await().atMost(Duration.ofSeconds(2)).pollInterval(Duration.ofMillis(20))
                .until(() -> redis.pttl(key) <= first - 200); // Redis's clock moves on

        long beforeRetry = redis.pttl(key);
        assertThat(limiter().tryAcquire("alice").allowed()).as("a retry inside the window").isFalse();
        long afterRetry = redis.pttl(key);

        assertThat(afterRetry)
                .as("PTTL of %s: %d ms before a refused retry, %d ms after", key, beforeRetry, afterRetry)
                .isLessThanOrEqualTo(beforeRetry);
    }

    @Test
    void aClientThatWaitsOutTheWindowGetsBackIn() {
        var key = limiter().key("alice");
        for (int i = 0; i <= properties.limit(); i++) limiter().tryAcquire("alice");
        await().atMost(Duration.ofSeconds(3)).until(() -> redis.exists(key) == 0); // Redis expired the window
        assertThat(limiter().tryAcquire("alice").allowed()).isTrue();
    }
}
