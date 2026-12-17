package com.engineeringwithspringboot.topk.systemtests.ep04;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.PgStats;
import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.topk.systemtests.support.Workload;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 4: what the counts cost to write. 10,000 views of 50 videos in one hour, most of them on a few videos (Zipf,
 * s = 1.1). The counts must be exact, and the rows Postgres reports written (inserted or updated) must stay under a
 * tenth of the views: at 700k views a second, a row per view is 700k row writes a second, whatever the sharding. The
 * episode keeps the baseline's layout (hour rows only), so a row per view is exactly what the source's first design
 * writes.
 */
abstract class WriteCostContract extends SystemTest {

    static final int VIEWS = 10_000;

    /** counter.ingest */
    abstract String ingest();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.COUNTER, "counter.ingest", ingest())
                .set(Service.COUNTER, "counter.flush-interval", "1s")
                .set(Service.COUNTER, "counter.windows", "hour-rows")
                .set(Service.COUNTER, "counter.rolling-hour", "tumbling")
                .set(Service.TOPK, "topk.reads", "on-demand");
    }

    @Override
    protected Instant start() {
        return Instant.parse("2026-12-01T10:10:00Z");
    }

    @Test
    void rowsWrittenStayFarBelowViews() {
        var views = Workload.zipf("v", 50, VIEWS, 1.1, 4, Instant.parse("2026-12-01T09:00:00Z"),
                Duration.ofHours(1));
        send(views);
        counter.awaitApplied();
        for (var window : List.of("hour", "all-time")) {
            assertThat(api.top(window, 10)).as(window).isEqualTo(truth.top(window, clock.instant(), 10));
        }

        long rows = PgStats.rowsWritten(system, counter.rowsWritten());
        System.out.printf("%s: %,d views -> %,d rows written (%.3f per view), %s flushes%n", ingest(), VIEWS, rows,
                (double) rows / VIEWS, counter.stats().get("flushes"));
        assertThat(rows).as("rows Postgres reports written for %,d views", VIEWS).isLessThanOrEqualTo(VIEWS / 10);
    }
}
