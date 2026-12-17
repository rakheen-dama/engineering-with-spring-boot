package com.engineeringwithspringboot.topk.systemtests.ep10;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.Infra;
import com.engineeringwithspringboot.topk.systemtests.support.Ranked;
import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.topk.systemtests.support.Workload;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.ScriptOutputType;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 10: approximate counts. The requirement changes from exact to "the right videos, with counts off by at most
 * a stated error": each estimate at least the true count (a Count-Min Sketch never under-counts) and at most
 * {@code error × views in the window} above it, and the true top 10 found. The memory is fixed by the error and
 * probability, whatever the number of videos: 60,000 views of 30,000 videos here (Zipf, s = 1.0).
 */
abstract class SketchContract extends SystemTest {

    static final int K = 10;
    static final double PROBABILITY = 0.001;

    /** counter.cms.error */
    abstract double error();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.COUNTER, "counter.mode", "cms")
                .set(Service.COUNTER, "counter.cms.error", error())
                .set(Service.COUNTER, "counter.cms.probability", PROBABILITY)
                .set(Service.TOPK, "topk.reads", "on-demand");
    }

    @Override
    protected Instant start() {
        return Instant.parse("2026-12-01T10:10:00Z");
    }

    @Test
    void theSketchFindsTheTopKWithinItsErrorBound() {
        send(Workload.zipf("v", 30_000, 60_000, 1.0, 10, Instant.parse("2026-12-01T09:00:00Z"),
                Duration.ofHours(1)));
        counter.awaitApplied();

        var now = clock.instant();
        long bound = (long) Math.ceil(error() * truth.total());
        for (var window : List.of("hour", "all-time")) {
            var exact = truth.counts(window, now);
            var expected = truth.top(window, now, K);
            var estimated = api.top(window, K);
            System.out.printf("%s (error %s, bound +%d): %s%n  exact:     %s%n  estimated: %s%n", window, error(),
                    bound, memory(), expected, estimated);
            assertThat(estimated).extracting(Ranked::videoId).as("the %s top %d videos", window, K)
                    .containsExactlyInAnyOrderElementsOf(expected.stream().map(Ranked::videoId).toList());
            for (var r : estimated) {
                assertThat(r.views()).as("%s's estimate", r.videoId())
                        .isBetween(exact.get(r.videoId()), exact.get(r.videoId()) + bound);
            }
        }
    }

    /** What Redis reports for the all-time sketch and its candidates, as counter-service's own Redis user. */
    private String memory() {
        var client = RedisClient.create(RedisURI.builder(RedisURI.create(Infra.redisUri()))
                .withAuthentication("counter", "counter".toCharArray()).build());
        try (var connection = client.connect()) {
            var redis = connection.sync();
            var sketch = system.sketchPrefix() + "cms:all-time:0";
            var candidates = system.sketchPrefix() + "top:all-time:0";
            List<Object> info = redis.eval("return redis.call('CMS.INFO', KEYS[1])", ScriptOutputType.MULTI, sketch);
            return "sketch %s: %,d bytes; candidates: %,d bytes".formatted(info, redis.memoryUsage(sketch),
                    redis.memoryUsage(candidates));
        } finally {
            client.shutdown();
        }
    }
}
