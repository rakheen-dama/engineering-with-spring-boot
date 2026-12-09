package com.engineeringwithspringboot.redis.replication;

import com.engineeringwithspringboot.redis.lock.LockScripts;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * ✅ Hold the lock only once a replica has it too. {@code WAIT 1 <ms>} blocks until one replica has
 * acknowledged this connection's writes, and returns how many did. If none did in time, give the lock
 * back and report failure: a failover could promote a replica without it.
 *
 * <p>The cost is availability: with no replica in reach, nobody gets the lock. And this is not consensus:
 * the Redis docs say WAIT "does not make Redis a strongly consistent store", and a failover can still
 * pick a replica that missed the write. For correctness, fence at the data layer (contention module).
 */
@Component("wait-ack")
class WaitAckLock implements ReplicatedLock {

    static final int REPLICAS = 1;
    static final Duration ACK_TIMEOUT = Duration.ofMillis(200);

    @Override
    public boolean tryAcquire(RedisCommands<String, String> primary, String name, String token, Duration ttl) {
        if (!ReplicatedLock.setIfAbsent(primary, name, token, ttl)) return false;
        long acked = primary.waitForReplication(REPLICAS, ACK_TIMEOUT.toMillis());
        if (acked >= REPLICAS) return true;
        primary.eval(LockScripts.RELEASE_IF_OWNER, ScriptOutputType.INTEGER, new String[] {ReplicatedLock.key(name)}, token);
        return false;
    }
}
