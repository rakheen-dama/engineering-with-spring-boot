package com.engineeringwithspringboot.topk.systemtests.ep05;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.topk.systemtests.support.Workload;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The final options (batched, offsets in the database) through an outage of counter-service's own databases. While
 * the shards refuse connections, flushes fail, and so does reading the stored positions to start again from. Views
 * keep arriving (Kafka holds them). Once the shards are back, the consumer must carry on by itself and count every
 * view exactly once.
 */
class DatabaseOutageTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.shards(2).set(Service.TOPK, "topk.reads", "on-demand");
    }

    @Override
    protected Instant start() {
        return Instant.parse("2026-12-01T10:10:00Z");
    }

    @Test
    void theConsumerResumesAfterItsDatabasesComeBack() throws Exception {
        send(Workload.zipf("v", 30, 1_000, 1.1, 7, Instant.parse("2026-12-01T09:00:00Z"), Duration.ofMinutes(20)));
        counter.awaitApplied();

        system.shardConnections(false);
        try {
            send(Workload.zipf("v", 30, 1_000, 1.1, 8, Instant.parse("2026-12-01T09:20:00Z"), Duration.ofMinutes(20)));
            Thread.sleep(8_000);   // longer than the pool's connection timeout (5 s): the position lookup fails too
        } finally {
            system.shardConnections(true);
        }
        counter.awaitApplied();

        var now = clock.instant();
        for (var window : List.of("hour", "all-time")) {
            assertThat(api.top(window, 30)).as(window).isEqualTo(truth.top(window, now, 30));
        }
    }
}
