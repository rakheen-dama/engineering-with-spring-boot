package com.engineeringwithspringboot.showcase.youtube.video.clips;

import com.engineeringwithspringboot.showcase.youtube.video.redis.RedisGate;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Clips in Redis, for every instance: a hash {@code clip:<id>} with the {@code version}, the {@code clip} as JSON and,
 * apart, the finished run ({@code processing}). A change writes the new version. <b>An older version never replaces a newer
 * one</b>: a reader that was slow to bring its copy from Postgres can't bring yesterday's status back.
 */
@Component
public class ClipCache {

    /** Changes that never reached Redis are older than this at the latest. */
    static final Duration TTL = Duration.ofMinutes(10);

    /** {@code ARGV}: version, clip, run (empty: none yet), TTL in seconds. Whether it was stored. */
    private static final RedisScript<Long> PUT = new DefaultRedisScript<>("""
            #!lua
            local held = tonumber(redis.call('HGET', KEYS[1], 'version') or '0')
            if held > tonumber(ARGV[1]) then return 0 end
            redis.call('HSET', KEYS[1], 'version', ARGV[1], 'clip', ARGV[2])
            if ARGV[3] ~= '' then redis.call('HSET', KEYS[1], 'processing', ARGV[3]) end
            redis.call('EXPIRE', KEYS[1], ARGV[4])
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final RedisGate gate;
    private final JsonMapper json;

    ClipCache(StringRedisTemplate redis, RedisGate gate, JsonMapper json) {
        this.redis = redis;
        this.gate = gate;
        this.json = json;
    }

    /** Throws {@link RedisGate.Away}. A copy that can't be read (another release's, say) counts as none. */
    Optional<Clip> get(UUID id) {
        var text = gate.ask(() -> redis.<String, String>opsForHash().get(key(id), "clip"));
        try {
            return Optional.ofNullable(text).map(clip -> json.readValue(clip, Clip.class));
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    /** The finished run of a clip, as JSON. Throws {@link RedisGate.Away}. */
    Optional<String> processing(UUID id) {
        return Optional.ofNullable(gate.ask(() -> redis.<String, String>opsForHash().get(key(id), "processing")));
    }

    /** Whether Redis has this version now. An unfinished clip isn't kept: each part reported would make its copy wrong. */
    public boolean put(Clip clip) {
        if (clip.status() == Status.OPENING || clip.status() == Status.UNFINISHED) {
            return false;
        }
        try {
            return gate.tell(() -> redis.execute(PUT, List.of(key(clip.id())), Integer.toString(clip.version()),
                    json.writeValueAsString(clip), clip.processing() == null ? "" : clip.processing(),
                    Long.toString(TTL.toSeconds()))) == 1;
        } catch (RedisGate.Away e) {
            return false;                            // before Redis is read again, Reopener writes what it missed
        }
    }

    private static String key(UUID id) {
        return "clip:" + id;
    }
}
