package com.engineeringwithspringboot.topk.systemtests.ep08;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.Analyze;
import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.topk.systemtests.support.View;
import com.engineeringwithspringboot.topk.systemtests.support.Workload;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 8: what one window's top K reads. November gets 40,000 views of 2,000 videos, spread over 40 hours of the
 * month, so the month holds tens of thousands of (video, hour) rows. The answer must be exact, and computing the
 * month's, the day's or all time's top 10 may read at most 2K rows on the shard (EXPLAIN ANALYZE): an index read of
 * the top, not a scan of the window.
 */
public abstract class WindowQueryContract extends SystemTest {

    static final int K = 10;

    /** counter.windows */
    protected abstract String windows();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.COUNTER, "counter.windows", windows())
                .set(Service.TOPK, "topk.reads", "on-demand");
    }

    @Test
    void aWindowsTopKReadsAboutKRows() throws Exception {
        var views = new ArrayList<View>();
        for (int h = 0; h < 40; h++) {
            var hour = Instant.parse("2026-11-01T00:00:00Z").plus(Duration.ofHours(h * 18L));
            views.addAll(Workload.zipf("v", 2_000, 1_000, 0.9, h, hour, Duration.ofMinutes(50)));
        }
        views.addAll(Workload.zipf("v", 2_000, 1_000, 0.9, 99, Instant.parse("2026-11-30T12:00:00Z"),
                Duration.ofHours(1)));
        send(views);
        counter.awaitApplied();
        Analyze.shards(system);

        var now = clock.instant();
        for (var window : List.of("day", "month", "all-time")) {
            eventually(() -> api.top(window, K), truth.top(window, now, K), Duration.ofSeconds(20));
        }
        for (var window : List.of("month", "day", "all-time")) {
            var explained = counter.explain(window, K);
            long rows = explained.get("rowsRead").asLong();
            System.out.printf("%s: %s top %d reads %,d rows%n", windows(), window, K, rows);
            assertThat(rows).as("rows read for the %s top %d: %s", window, K, explained.get("queries"))
                    .isLessThanOrEqualTo(2L * K);
        }
    }
}
