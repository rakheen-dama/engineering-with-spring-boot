package com.engineeringwithspringboot.redis.ratelimit;

import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * ✅ A sorted set per client: one member per allowed request, scored by when it happened (Redis's clock,
 * {@code TIME}). Drop members older than one window, count the rest, and add this request only if there is
 * room. Never more than N in any window-long stretch. One Lua script, so the count-then-add is atomic.
 */
@Component("sliding")
class SlidingWindow implements RateLimiter {

    static final String SCRIPT = """
            local time = redis.call('TIME')
            local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
            local window = tonumber(ARGV[1])
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now - window)
            if redis.call('ZCARD', KEYS[1]) < tonumber(ARGV[2]) then
              redis.call('ZADD', KEYS[1], now, ARGV[3])
              redis.call('PEXPIRE', KEYS[1], window)
              return {1, 0}
            end
            local oldest = redis.call('ZRANGE', KEYS[1], 0, 0, 'WITHSCORES')
            return {0, tonumber(oldest[2]) + window - now}
            """;

    private final RedisCommands<String, String> redis;
    private final RateLimitProperties properties;

    SlidingWindow(RedisCommands<String, String> redis, RateLimitProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    @Override
    public String key(String client) {
        return "rate:sliding:" + client;
    }

    @Override
    public Decision tryAcquire(String client) {
        List<Long> reply = redis.eval(SCRIPT, ScriptOutputType.MULTI, new String[] {key(client)},
                Long.toString(properties.window().toMillis()), Integer.toString(properties.limit()),
                UUID.randomUUID().toString());
        return new Decision(reply.get(0) == 1, reply.get(1));
    }
}
