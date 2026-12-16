package com.engineeringwithspringboot.youtube.video.metadata;

import com.engineeringwithspringboot.youtube.video.VideoProperties;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Cached, and every committed change deletes the entry: the next read refills it from Postgres. The TTL stays as a
 * safety net for the race it doesn't close (a reader that loaded the old row before the change and stores it after
 * the delete), which scaling-reads' versioned cache closes.
 */
@Component
@ConditionalOnProperty(name = "video.cache.mode", havingValue = "evict-on-update", matchIfMissing = true)
class EvictOnUpdateCache extends RedisCache {

    EvictOnUpdateCache(StringRedisTemplate redis, JsonMapper json, VideoProperties properties,
                       @Value("${video.cache.prefix:}") String prefix) {
        super(redis, json, properties.cache().ttl(), prefix);
    }

    @Override
    public void changed(UUID id) {
        evict(id);
    }
}
