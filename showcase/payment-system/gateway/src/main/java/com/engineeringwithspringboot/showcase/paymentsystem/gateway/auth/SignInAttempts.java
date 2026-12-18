package com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth;

import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Slows down guessing: at most {@value #LIMIT} sign-ins per username and minute, over all gateways, whether the account
 * exists or not. An attempt is counted before the password is looked at, so many at once get no extra tries; a right
 * password clears the count. The username is hashed: people type passwords into that field.
 */
@Component
class SignInAttempts {

    static final int LIMIT = 10;
    static final Duration WINDOW = Duration.ofMinutes(1);

    private static final RedisScript<Long> COUNT = new DefaultRedisScript<>("""
            local n = redis.call('INCR', KEYS[1])
            if n == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return n""", Long.class);

    private final StringRedisTemplate redis;

    SignInAttempts(StringRedisTemplate redis) {
        this.redis = redis;
    }

    boolean allowed(String username) {
        return redis.execute(COUNT, List.of(key(username)), String.valueOf(WINDOW.toMillis())) <= LIMIT;
    }

    void clear(String username) {
        redis.delete(key(username));
    }

    private static String key(String username) {
        return "copperbell:sign-in:" + HexFormat.of().formatHex(Accounts.sha256(username));
    }
}
