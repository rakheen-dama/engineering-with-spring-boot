package com.engineeringwithspringboot.redis.replication;

import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * ❌ The primary said OK, so I hold the lock. If the primary fails over before the replica has the key,
 * the promoted replica has never heard of this lock and hands it to the next client too.
 */
@Component("async-lock")
class AsyncLock implements ReplicatedLock {

    @Override
    public boolean tryAcquire(RedisCommands<String, String> primary, String name, String token, Duration ttl) {
        return ReplicatedLock.setIfAbsent(primary, name, token, ttl);
    }
}
