package com.engineeringwithspringboot.redis.replication;

import io.lettuce.core.SetArgs;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;

/**
 * Episode 5: the episode 3 lock on a primary that has a replica. Replication is asynchronous: the primary
 * replies OK before any replica has the write. The primary is passed in, because a failover changes which
 * server it is.
 */
public interface ReplicatedLock {

    static String key(String name) {
        return "lock:" + name;
    }

    boolean tryAcquire(RedisCommands<String, String> primary, String name, String token, Duration ttl);

    static boolean setIfAbsent(RedisCommands<String, String> primary, String name, String token, Duration ttl) {
        return "OK".equals(primary.set(key(name), token, SetArgs.Builder.nx().px(ttl.toMillis())));
    }
}
