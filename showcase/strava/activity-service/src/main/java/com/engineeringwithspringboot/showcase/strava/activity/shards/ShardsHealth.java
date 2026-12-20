package com.engineeringwithspringboot.showcase.strava.activity.shards;

import com.engineeringwithspringboot.showcase.strava.activity.support.DatabaseErrors;
import com.engineeringwithspringboot.showcase.strava.activity.support.Deadline;
import java.time.Duration;
import org.springframework.boot.health.contributor.AbstractHealthIndicator;
import org.springframework.boot.health.contributor.Health;
import org.springframework.stereotype.Component;

/**
 * Readiness' {@code shards}: all of them answer. One whose connections are all in use is answering, so it isn't asked: a
 * question would wait in line, which says nothing about the database.
 */
@Component("shardsHealthIndicator")
class ShardsHealth extends AbstractHealthIndicator {

    private static final Duration PATIENCE = Duration.ofMillis(1_900);

    private final Shards shards;

    ShardsHealth(Shards shards) {
        super("a shard doesn't answer");
        this.shards = shards;
    }

    @Override
    protected void doHealthCheck(Health.Builder health) {
        try {
            Deadline.within(new Deadline(PATIENCE), () -> shards.ask(shards.all(), shard -> shard.crowded()
                    || shard.db().sql("SELECT true").query(Boolean.class).single()));
        } catch (RuntimeException e) {
            if (!DatabaseErrors.tooSlow(e)) {
                throw e;
            }
        }
        health.up();
    }
}
