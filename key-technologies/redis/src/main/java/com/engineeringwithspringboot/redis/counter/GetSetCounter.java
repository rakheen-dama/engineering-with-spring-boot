package com.engineeringwithspringboot.redis.counter;

import io.lettuce.core.api.sync.RedisCommands;
import org.springframework.stereotype.Component;

/**
 * ❌ Read the count, add one in Java, write it back: two commands. Redis runs each command alone, but
 * nothing stops another client's GET landing between this client's GET and SET. Both write the same
 * number, and a view is lost. Redis executes every SET it is sent; the count is still wrong.
 */
@Component("get-set")
class GetSetCounter implements ViewCounter {

    private final RedisCommands<String, String> redis;

    GetSetCounter(RedisCommands<String, String> redis) {
        this.redis = redis;
    }

    @Override
    public void view(String productId) {
        var current = redis.get(ViewCounter.key(productId));
        long views = current == null ? 0 : Long.parseLong(current);
        redis.set(ViewCounter.key(productId), Long.toString(views + 1));
    }
}
