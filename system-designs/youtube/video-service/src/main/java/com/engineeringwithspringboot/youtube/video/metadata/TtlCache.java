package com.engineeringwithspringboot.youtube.video.metadata;

import com.engineeringwithspringboot.youtube.video.VideoProperties;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * ❌ Cached until the entry expires, and changes don't touch it: a video read while it was processing stays
 * "processing" for viewers until the TTL runs out, although processing told video-service it is ready.
 */
@Component
@ConditionalOnProperty(name = "video.cache.mode", havingValue = "ttl")
class TtlCache extends RedisCache {

    TtlCache(StringRedisTemplate redis, JsonMapper json, VideoProperties properties,
             @Value("${video.cache.prefix:}") String prefix) {
        super(redis, json, properties.cache().ttl(), prefix);
    }

    @Override
    public void changed(UUID id) {
        // nothing: the entry expires on its own
    }
}
