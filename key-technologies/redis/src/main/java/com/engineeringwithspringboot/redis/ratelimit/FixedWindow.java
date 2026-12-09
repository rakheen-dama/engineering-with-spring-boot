package com.engineeringwithspringboot.redis.ratelimit;

import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * ✅ The same counter, but the expiry is set only by the request that created it ({@code INCR} returned 1),
 * and both run in one Lua script, so no crash can split them. The window ends where it started.
 *
 * <p>Trade-off: windows are fixed, so a client can send N at the end of one window and N at the start of the
 * next: 2N in a moment. The sliding window does not allow that.
 */
@Component("fixed")
class FixedWindow implements RateLimiter {

    static final String SCRIPT = """
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return {count, redis.call('PTTL', KEYS[1])}
            """;

    private final RedisCommands<String, String> redis;
    private final RateLimitProperties properties;

    FixedWindow(RedisCommands<String, String> redis, RateLimitProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    @Override
    public String key(String client) {
        return "rate:fixed:" + client;
    }

    @Override
    public Decision tryAcquire(String client) {
        List<Long> reply = redis.eval(SCRIPT, ScriptOutputType.MULTI, new String[] {key(client)},
                Long.toString(properties.window().toMillis()));
        return reply.get(0) <= properties.limit() ? new Decision(true, 0) : new Decision(false, reply.get(1));
    }
}
