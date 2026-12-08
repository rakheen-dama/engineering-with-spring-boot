package com.engineeringwithspringboot.redis.ratelimit;

/** Episode 6: allow at most N requests per client per window; tell a refused client when to come back. */
public interface RateLimiter {

    record Decision(boolean allowed, long retryAfterMillis) {
    }

    Decision tryAcquire(String client);

    /** The key this limiter keeps the client's state in, so a contract can ask Redis about it. */
    String key(String client);
}
