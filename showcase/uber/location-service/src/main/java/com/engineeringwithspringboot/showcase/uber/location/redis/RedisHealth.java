package com.engineeringwithspringboot.showcase.uber.location.redis;

import io.lettuce.core.api.sync.BaseRedisCommands;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/** Readiness' {@code redis} part: every server answers. Without one of them nobody knows who is in its regions. */
@Component("redisHealthIndicator")
class RedisHealth implements HealthIndicator {

    private final RedisServers servers;

    RedisHealth(RedisServers servers) {
        this.servers = servers;
    }

    @Override
    public Health health() {
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var answers = servers.all().stream()
                    .map(redis -> CompletableFuture.supplyAsync(() -> answers(redis), threads)).toList();
            return answers.stream().allMatch(CompletableFuture::join) ? Health.up().build() : Health.down().build();
        }
    }

    private static boolean answers(Redis redis) {
        try {
            redis.ask(BaseRedisCommands::ping);
            return true;
        } catch (Redis.Away e) {
            return false;
        }
    }
}
