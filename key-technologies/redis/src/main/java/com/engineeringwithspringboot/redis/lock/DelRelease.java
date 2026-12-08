package com.engineeringwithspringboot.redis.lock;

import io.lettuce.core.api.sync.RedisCommands;
import org.springframework.stereotype.Component;

/**
 * ❌ Release with a plain {@code DEL}. If this holder was slow and its lease ran out, someone else holds
 * the lock now, and this DEL frees <em>their</em> lock. A third client walks straight in.
 */
@Component("del-release")
class DelRelease extends SetNxLock {

    DelRelease(RedisCommands<String, String> redis) {
        super(redis);
    }

    @Override
    public boolean release(String name, String token) {
        return redis.del(Lock.key(name)) == 1;
    }
}
