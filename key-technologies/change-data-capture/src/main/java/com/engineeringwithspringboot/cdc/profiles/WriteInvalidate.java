package com.engineeringwithspringboot.cdc.profiles;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * ✅ The writer has the id in hand: delete the key right after the update commits. The next read, by the same
 * user or anyone else, misses and loads the new name. No connector, no topic, no consumer.
 * (A reader racing the writer can still put an old value back; scaling-reads episode 4 covers that race.)
 */
@Component("write-invalidate")
class WriteInvalidate extends ProfileCache {

    WriteInvalidate(Profiles profiles, StringRedisTemplate redis) {
        super(profiles, redis);
    }

    @Override
    public String name() {
        return "write-invalidate";
    }

    @Override
    public void rename(long id, String displayName) {
        profiles.rename(id, displayName);   // commits
        redis.delete(key(id));              // then forget the old copy
    }
}
