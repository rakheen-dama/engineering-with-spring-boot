package com.engineeringwithspringboot.topk.systemtests.ep02;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.HeldMisses;
import com.engineeringwithspringboot.topk.systemtests.support.Readers;
import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Episode 2: how a top-K read is answered. The requirements: tens of milliseconds, a view counted within a minute,
 * and (at YouTube's read rate) reads must not each cost a computation over the counts. A computation is counted by
 * counter-service each time it answers {@code /internal/top-k}.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
abstract class ReadsContract extends SystemTest {

    static final int READERS = 100;

    private final HeldMisses misses = new HeldMisses(Duration.ofMillis(1500));

    /** topk.reads */
    abstract String reads();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.TOPK, "topk.reads", reads())
                .bean(Service.TOPK, misses);
    }

    @Override
    protected Instant start() {
        return Instant.parse("2026-12-01T00:59:30Z");
    }

    /**
     * At 01:00 "the last hour" becomes 00:00-01:00: a new window. A hundred readers ask for it at once. Whatever the
     * number of readers, the shards may see at most one computation of it caused by reads.
     */
    @Test
    @Order(1)
    void aWindowRolloverCostsTheShardsAtMostOneComputation() throws Exception {
        send(views("v-was-trending", 40, Instant.parse("2026-11-30T23:30:00Z")));
        send(views("v-new", 25, Instant.parse("2026-12-01T00:40:00Z")));
        send(views("v-steady", 10, Instant.parse("2026-12-01T00:10:00Z")));
        counter.awaitApplied();
        eventually(() -> api.top("hour", 10), truth.top("hour", clock.instant(), 10), Duration.ofSeconds(10));

        clock.set(Instant.parse("2026-12-01T01:00:05Z"));
        long before = counter.requestComputations();
        misses.arm(READERS);
        var statuses = Readers.readTogether(api, READERS, "hour", 10);
        long computations = counter.requestComputations() - before;

        System.out.printf("%s: %d readers at the rollover -> %d computations on the shards, statuses %s%n",
                reads(), READERS, computations, statuses.stream().distinct().toList());
        assertThat(computations)
                .as("computations caused by %d readers of one new window", READERS).isLessThanOrEqualTo(1);
        assertThat(statuses).containsOnly(200);
        // And the answer moves to the new hour, 00:00-01:00 (within a publish interval for precomputed reads).
        var expected = "2026-12-01T00:00:00Z " + truth.top("hour", clock.instant(), 10);
        eventually(() -> {
            var response = api.topK("hour", 10);
            return response.body().get("start").asString() + " " + response.videos();
        }, expected, Duration.ofSeconds(10));
    }

    /**
     * A view that happened at 01:59:50 arrives at 02:00:20, after "the last hour" (01:00-02:00) has been read once.
     * The requirement allows it a minute: by 02:01 the window's top K must count it.
     */
    @Test
    @Order(2)
    void aLateViewIsCountedWithinAMinute() {
        clock.set(Instant.parse("2026-12-01T01:59:30Z"));
        send(views("v-early", 30, Instant.parse("2026-12-01T01:20:00Z")));
        send(views("v-second", 20, Instant.parse("2026-12-01T01:30:00Z")));
        counter.awaitApplied();
        clock.set(Instant.parse("2026-12-01T02:00:05Z"));
        eventually(() -> api.top("hour", 10), truth.top("hour", clock.instant(), 10), Duration.ofSeconds(10));

        clock.set(Instant.parse("2026-12-01T02:00:20Z"));
        send(views("v-late", 50, Instant.parse("2026-12-01T01:59:50Z")));
        counter.awaitApplied();
        clock.set(Instant.parse("2026-12-01T02:01:00Z"));

        var expected = truth.top("hour", clock.instant(), 10);
        assertThat(expected.getFirst().videoId()).isEqualTo("v-late");
        var seen = org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10))
                .alias("the last hour's top K, once the late view is in").pollInterval(Duration.ofMillis(200))
                .until(() -> api.top("hour", 10), expected::equals);
        assertThat(seen).isEqualTo(expected);
    }
}
