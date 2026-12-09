package com.engineeringwithspringboot.redis.ratelimit;

import io.lettuce.core.api.sync.RedisCommands;
import org.springframework.stereotype.Component;

/**
 * ❌ {@code INCR} the client's counter, then {@code PEXPIRE} it to one window, on every request. Each
 * refused retry pushes the window's end forward again, so a client that keeps retrying stays locked out
 * for as long as it retries. (Two commands also leave a gap: a crash after INCR leaves a counter with no
 * expiry, locked out for good.)
 */
@Component("fixed-naive")
class FixedWindowNaive implements RateLimiter {

    private final RedisCommands<String, String> redis;
    private final RateLimitProperties properties;

    FixedWindowNaive(RedisCommands<String, String> redis, RateLimitProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    @Override
    public String key(String client) {
        return "rate:fixed-naive:" + client;
    }

    @Override
    public Decision tryAcquire(String client) {
        long count = redis.incr(key(client));
        redis.pexpire(key(client), properties.window().toMillis());
        return count <= properties.limit() ? new Decision(true, 0) : new Decision(false, redis.pttl(key(client)));
    }
}
