package com.engineeringwithspringboot.redis.cache;

import org.springframework.stereotype.Component;

/**
 * ✅ When memory is full, Redis evicts keys it estimates were least recently used (it samples a few keys
 * rather than keeping an exact LRU list) and the write goes through. Every key is a candidate, TTL or not.
 */
@Component("allkeys-lru")
class AllKeysLru implements EvictionPolicy {

    @Override
    public String policy() {
        return "allkeys-lru";
    }
}
