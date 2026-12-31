package com.engineeringwithspringboot.showcase.topk.toptitles.snapshots;

import com.engineeringwithspringboot.showcase.topk.toptitles.redis.Redis;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/** Readiness' {@code figures} part: Redis answers and holds them. They may be old, and Kafka may be away. */
@Component("figuresHealthIndicator")
class FiguresHealth implements HealthIndicator {

    private final Snapshots snapshots;

    FiguresHealth(Snapshots snapshots) {
        this.snapshots = snapshots;
    }

    @Override
    public Health health() {
        try {
            return snapshots.full() ? Health.up().build() : Health.down().build();
        } catch (Redis.Away e) {
            return Health.down().build();
        }
    }
}
