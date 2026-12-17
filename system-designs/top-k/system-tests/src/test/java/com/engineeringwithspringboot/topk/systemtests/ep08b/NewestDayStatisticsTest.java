package com.engineeringwithspringboot.topk.systemtests.ep08b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.topk.systemtests.support.View;
import com.engineeringwithspringboot.topk.systemtests.support.Workload;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

/**
 * Episode 8b: the newest day, the one readers ask for, is the one the planner's statistics are most likely not to
 * know yet. Here they were taken when the day aggregate held November 1-19 only, every one of those days in their list
 * of most common values; a day missing from that list is then estimated at 1 row. The day's top 10 must still be an
 * index read of about 10 rows, not all of the day's rows and a sort (as when TimescaleDB's own single-column index on
 * the aggregate competed with ours: 3 runs in 10 of {@link ContinuousAggregatesQueryTest}).
 */
class NewestDayStatisticsTest extends SystemTest {

    static final int K = 10;

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.COUNTER, "counter.windows", "continuous-aggregates")
                .set(Service.COUNTER, "counter.publish-interval", "1h")   // this test refreshes, not the publisher
                .set(Service.TOPK, "topk.reads", "on-demand");
    }

    @Test
    void theNewestDaysTopKIsAnIndexReadWhateverTheStatisticsKnow() throws Exception {
        var views = new ArrayList<View>();
        for (int h = 0; h < 40; h++) {
            var hour = Instant.parse("2026-11-01T00:00:00Z").plus(Duration.ofHours(h * 18L));
            views.addAll(Workload.zipf("v", 2_000, 1_000, 0.9, h, hour, Duration.ofMinutes(50)));
        }
        views.addAll(Workload.zipf("v", 2_000, 1_000, 0.9, 99, Instant.parse("2026-11-30T12:00:00Z"),
                Duration.ofHours(1)));
        send(views);
        counter.awaitApplied();

        try (var shard = system.shard(0); var sql = shard.createStatement()) {
            sql.execute("CALL refresh_continuous_aggregate('cagg_views_by_day', '2026-11-01', '2026-11-20')");
            sql.execute("ANALYZE");
            sql.execute("CALL refresh_continuous_aggregate('cagg_views_by_day', '2026-11-20', '2026-12-02')");
        }

        var explained = counter.explain("day", K);
        long rows = explained.get("rowsRead").asLong();
        System.out.printf("the newest day's top %d, statistics from Nov 1-19: %,d rows read%n", K, rows);
        assertThat(api.top("day", K)).isEqualTo(truth.top("day", clock.instant(), K));
        assertThat(rows).as("rows read: %s", explained.get("queries")).isLessThanOrEqualTo(2L * K);
    }
}
