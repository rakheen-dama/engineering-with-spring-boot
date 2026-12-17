package com.engineeringwithspringboot.topk.systemtests.ep05;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.CrashAfterCommit;
import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.topk.systemtests.support.Workload;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 5: batched counting, and a crash between writing a batch and recording how far it read. The requirement is
 * exact counts, so after a restart every view must be counted exactly once: no view lost (the counts are behind the
 * position) and none counted twice (the position is behind the counts). The source leaves this to Flink's
 * checkpoints; a hand-written consumer has to store its position itself.
 */
abstract class CrashContract extends SystemTest {

    private final CrashAfterCommit crash = new CrashAfterCommit();

    /** counter.offsets */
    abstract String offsets();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.COUNTER, "counter.ingest", "batched")
                .set(Service.COUNTER, "counter.offsets", offsets())
                .set(Service.TOPK, "topk.reads", "on-demand")
                .bean(Service.COUNTER, crash);
    }

    @Override
    protected Instant start() {
        return Instant.parse("2026-12-01T10:10:00Z");
    }

    @Test
    void aCrashAfterCommittingCountsEveryViewExactlyOnce() throws InterruptedException {
        send(Workload.zipf("v", 30, 2_000, 1.1, 5, Instant.parse("2026-12-01T09:00:00Z"), Duration.ofMinutes(30)));
        counter.awaitApplied();

        crash.arm();
        send(Workload.zipf("v", 30, 1_000, 1.1, 6, Instant.parse("2026-12-01T09:30:00Z"), Duration.ofMinutes(30)));
        assertThat(crash.awaitCrash()).as("the consumer crashed after a commit").isTrue();
        system.stop(Service.COUNTER);
        system.start(Service.COUNTER);
        counter.awaitApplied();

        var now = clock.instant();
        for (var window : List.of("hour", "all-time")) {
            assertThat(api.top(window, 30)).as("%s after the crash and restart", window)
                    .isEqualTo(truth.top(window, now, 30));
        }
    }
}
