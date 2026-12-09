package com.engineeringwithspringboot.redis.lock;

import java.time.Duration;
import java.util.Optional;

/**
 * Episode 3: a lease on a Redis key. {@code SET lock:<name> <token> NX PX <ttl>}: NX sets it only if
 * nobody holds it; PX makes a crashed holder's lease run out on its own; the random token says who holds it.
 */
public interface Lock {

    static String key(String name) {
        return "lock:" + name;
    }

    /** The holder's token, or empty if someone else holds the lock. */
    Optional<String> tryAcquire(String name, Duration ttl);

    /** Gives the lock back; true if this call deleted the key. */
    boolean release(String name, String token);
}
