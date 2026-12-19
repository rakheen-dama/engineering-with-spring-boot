package com.engineeringwithspringboot.showcase.youtube.video.clips;

import com.engineeringwithspringboot.showcase.youtube.video.redis.RedisGate;
import com.engineeringwithspringboot.showcase.youtube.video.support.PollLog;
import java.time.Duration;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Asks once a second whether Redis is back. Before anything is read from it, every clip that changed while one of its
 * copies could still be there is written again: the change may have found nobody to tell.
 */
@Component
class Reopener {

    private static final Duration COPIES_LIVE = ClipCache.TTL.plusMinutes(1);

    private final RedisGate gate;
    private final StringRedisTemplate redis;
    private final Clips clips;
    private final ClipCache cache;
    private final PollLog log = new PollLog(LoggerFactory.getLogger(Reopener.class), "bringing Redis up to date");

    Reopener(RedisGate gate, StringRedisTemplate redis, Clips clips, ClipCache cache) {
        this.gate = gate;
        this.redis = redis;
        this.clips = clips;
        this.cache = cache;
    }

    @Scheduled(fixedDelay = 1_000)
    void look() {
        if (!gate.isOpen()) {
            log.poll(this::open);
        }
    }

    private void open() {
        try {
            ((LettuceConnectionFactory) redis.getRequiredConnectionFactory()).resetConnection();
            gate.open(() -> "PONG".equals(redis.execute((RedisCallback<String>) c -> c.commands().ping())),
                    () -> clips.changedWithin(COPIES_LIVE).forEach(cache::put));
        } catch (RedisGate.Away e) {
            // the gate stays closed, and has said so in the log
        }
    }
}
