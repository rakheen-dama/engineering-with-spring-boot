package com.engineeringwithspringboot.showcase.strava.leaderboard.redis;

import io.lettuce.core.api.sync.BaseRedisCommands;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/** Readiness' {@code redis} part. */
@Component("redisHealthIndicator")
class RedisHealth implements HealthIndicator {

    private final Redis redis;

    RedisHealth(Redis redis) {
        this.redis = redis;
    }

    @Override
    public Health health() {
        try {
            redis.ask(BaseRedisCommands::ping);
            return Health.up().build();
        } catch (Redis.Away e) {
            return Health.down().build();
        }
    }
}
