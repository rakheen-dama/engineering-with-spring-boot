package com.engineeringwithspringboot.youtube.video.metadata;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Cache-aside in Redis, shared by every video-service instance: a miss reads Postgres and stores the row for
 * {@code ttl}. What happens when the row changes is the subclass's choice.
 */
abstract class RedisCache implements MetadataCache {

    private static final Logger log = LoggerFactory.getLogger(RedisCache.class);

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final Duration ttl;
    private final String prefix;

    RedisCache(StringRedisTemplate redis, JsonMapper json, Duration ttl, String prefix) {
        this.redis = redis;
        this.json = json;
        this.ttl = ttl;
        this.prefix = prefix;
    }

    /** From Redis if it has the video; otherwise (or if Redis can't be reached) from Postgres. */
    @Override
    public Optional<Video> get(UUID id, Function<UUID, Optional<Video>> load) {
        try {
            var cached = redis.opsForValue().get(key(id));
            if (cached != null) {
                return Optional.of(json.readValue(cached, Video.class));
            }
        } catch (DataAccessException e) {
            log.warn("Redis unavailable; reading video {} from Postgres: {}", id, e.getMessage());
            return load.apply(id);
        }
        var video = load.apply(id);
        try {
            video.ifPresent(v -> redis.opsForValue().set(key(id), json.writeValueAsString(v), ttl));
        } catch (DataAccessException e) {
            log.warn("Redis unavailable; video {} not cached: {}", id, e.getMessage());
        }
        return video;
    }

    /** Deletes the entry. If Redis can't be reached, the entry (if any) lives until its TTL. */
    protected void evict(UUID id) {
        try {
            redis.delete(key(id));
        } catch (DataAccessException e) {
            log.warn("Redis unavailable; video {}'s entry stays until it expires: {}", id, e.getMessage());
        }
    }

    private String key(UUID id) {
        return prefix + "video:" + id;
    }
}
