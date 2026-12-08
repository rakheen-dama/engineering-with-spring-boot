package com.engineeringwithspringboot.redis.lock;

import io.lettuce.core.SetArgs;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/** Both strategies acquire the same way; they differ only in how they give the lock back. */
abstract class SetNxLock implements Lock {

    protected final RedisCommands<String, String> redis;

    SetNxLock(RedisCommands<String, String> redis) {
        this.redis = redis;
    }

    @Override
    public Optional<String> tryAcquire(String name, Duration ttl) {
        var token = UUID.randomUUID().toString();
        var reply = redis.set(Lock.key(name), token, SetArgs.Builder.nx().px(ttl.toMillis()));
        return "OK".equals(reply) ? Optional.of(token) : Optional.empty();
    }
}
