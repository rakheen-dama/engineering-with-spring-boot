package com.engineeringwithspringboot.topk.systemtests.ep09;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.Analyze;
import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.topk.systemtests.support.View;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import org.junit.jupiter.api.Test;

/**
 * Episode 9: the last 60 minutes, sliding by the minute ({@code window=rolling-hour}). At 10:06 that is 09:06-10:06.
 * {@code v-peaked} had its views at 09:01-09:05, {@code v-rising} at 10:00-10:05, and 200 other videos are viewed
 * every minute of the hour (12,000 (video, minute) rows). The answer must be exact, a late view inside the window
 * must count (one outside it must not), and a refresh may read at most a tenth of the window's minute rows.
 */
abstract class RollingHourContract extends SystemTest {

    static final int K = 5;

    /** counter.rolling-hour */
    abstract String rollingHour();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.COUNTER, "counter.rolling-hour", rollingHour())
                .set(Service.TOPK, "topk.reads", "on-demand");
    }

    @Override
    protected Instant start() {
        return Instant.parse("2026-12-01T10:06:30Z");
    }

    @Test
    void theLastSixtyMinutesAreExactAndCheapToRefresh() throws Exception {
        var views = new ArrayList<View>();
        for (int m = 1; m <= 5; m++) {
            views.addAll(views("v-peaked", 30, Instant.parse("2026-12-01T09:%02d:10Z".formatted(m))));
            views.addAll(views("v-rising", 25, Instant.parse("2026-12-01T10:%02d:10Z".formatted(m - 1))));
        }
        var minuteRows = new HashSet<String>();
        for (int m = 0; m < 66; m++) {
            var minute = Instant.parse("2026-12-01T09:00:20Z").plus(Duration.ofMinutes(m));
            for (int v = 0; v < 200; v++) {
                views.add(new View("v-steady-" + v, "u-" + v, minute));
                minuteRows.add(v + "@" + m);
            }
        }
        send(views);
        counter.awaitApplied();
        var now = clock.instant();
        var expected = truth.top("rolling-hour", now, K);
        assertThat(expected.getFirst().videoId()).isEqualTo("v-rising");
        eventually(() -> api.top("rolling-hour", K), expected, Duration.ofSeconds(10));

        // Late views: one minute inside the window (09:06), one just outside it (09:05).
        send(views("v-late", 200, Instant.parse("2026-12-01T09:06:00Z")));
        send(views("v-too-late", 500, Instant.parse("2026-12-01T09:05:59Z")));
        counter.awaitApplied();
        eventually(() -> api.top("rolling-hour", K), truth.top("rolling-hour", now, K), Duration.ofSeconds(10));

        // Views in the current minute (10:06) are not in the window yet; a minute later they are, and 09:06's are out.
        send(views("v-now", 300, Instant.parse("2026-12-01T10:06:10Z")));
        counter.awaitApplied();
        assertThat(truth.top("rolling-hour", now, K)).extracting(r -> r.videoId()).doesNotContain("v-now");
        eventually(() -> api.top("rolling-hour", K), truth.top("rolling-hour", now, K), Duration.ofSeconds(10));
        var later = clock.set(Instant.parse("2026-12-01T10:07:30Z"));
        var slid = truth.top("rolling-hour", later, K);
        assertThat(slid).extracting(r -> r.videoId()).contains("v-now").doesNotContain("v-late");
        eventually(() -> api.top("rolling-hour", K), slid, Duration.ofSeconds(10));

        Analyze.shards(system);
        long rows = counter.explain("rolling-hour", K).get("rowsRead").asLong();
        long windowRows = 60L * 200;
        System.out.printf("%s: a refresh of the rolling hour reads %,d rows (the window holds %,d minute rows)%n",
                rollingHour(), rows, windowRows);
        assertThat(rows).as("rows read by a refresh").isLessThanOrEqualTo(windowRows / 10);
    }
}
