package com.engineeringwithspringboot.redis.counter;

import io.lettuce.core.api.sync.RedisCommands;
import org.springframework.stereotype.Component;

/**
 * ✅ {@code INCR}: the read, the add and the write are one command. Redis runs commands one at a time on
 * one thread, so no other command can land in the middle. No lock, no retry.
 */
@Component("incr")
class IncrCounter implements ViewCounter {

    private final RedisCommands<String, String> redis;

    IncrCounter(RedisCommands<String, String> redis) {
        this.redis = redis;
    }

    @Override
    public void view(String productId) {
        redis.incr(ViewCounter.key(productId));
    }
}
