package com.engineeringwithspringboot.topk.systemtests.ep03;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * Episode 3: counter-service (or its databases) goes down for longer than a snapshot's TTL. Reads are topk-service's
 * job and must keep working: with the last snapshot, labelled with the window it covers and when it was computed, so
 * a reader can see it is stale. Views keep being taken (Kafka holds them), and once counter-service is back it
 * catches up and the answers are fresh again.
 */
abstract class CounterDownContract extends SystemTest {

    static final Duration SNAPSHOT_TTL = Duration.ofSeconds(3);

    /** topk.on-stale */
    abstract String onStale();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.TOPK, "topk.reads", "precomputed")
                .set(Service.TOPK, "topk.on-stale", onStale())
                .set(Service.TOPK, "topk.snapshot-ttl", SNAPSHOT_TTL.toMillis() + "ms");
    }

    @Override
    protected Instant start() {
        return Instant.parse("2026-12-01T10:20:00Z");
    }

    @Test
    void readsOutliveCounterServiceAndCatchUpAfter() throws InterruptedException {
        send(views("v-morning", 30, Instant.parse("2026-12-01T09:15:00Z")));
        send(views("v-later", 20, Instant.parse("2026-12-01T09:45:00Z")));
        counter.awaitApplied();
        var before = eventually(() -> api.top("hour", 10), truth.top("hour", clock.instant(), 10),
                Duration.ofSeconds(10));

        system.stop(Service.COUNTER);
        clock.set(Instant.parse("2026-12-01T10:31:00Z"));
        send(views("v-during-outage", 50, Instant.parse("2026-12-01T10:30:00Z")));   // still taken: 202
        Thread.sleep(SNAPSHOT_TTL.plusSeconds(1).toMillis());                         // longer than a snapshot's TTL
        clock.set(Instant.parse("2026-12-01T11:05:00Z"));                             // and the hour rolls over

        var stale = api.topK("hour", 10);
        assertThat(stale.status()).as("a read while counter-service is down: %s", stale.body()).isEqualTo(200);
        assertThat(stale.videos()).as("the last snapshot").isEqualTo(before);
        assertThat(stale.body().get("start").asString())
                .as("labelled with the window it covers, not the one asked for").isEqualTo("2026-12-01T09:00:00Z");

        system.start(Service.COUNTER);
        var fresh = eventually(() -> api.top("hour", 10), truth.top("hour", clock.instant(), 10),
                Duration.ofSeconds(20));
        assertThat(fresh.getFirst().videoId()).isEqualTo("v-during-outage");
    }
}
