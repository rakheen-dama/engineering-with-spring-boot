package com.engineeringwithspringboot.redis.cache;

import org.springframework.stereotype.Component;

/**
 * ❌ The default. Redis evicts nothing: once memory is full, every command that could grow memory
 * (SET included) is refused with {@code OOM command not allowed when used memory > 'maxmemory'}.
 * Reads still work. For a database that is the safe choice; for a cache it means cache writes fail.
 */
@Component("noeviction")
class NoEviction implements EvictionPolicy {

    @Override
    public String policy() {
        return "noeviction";
    }
}
