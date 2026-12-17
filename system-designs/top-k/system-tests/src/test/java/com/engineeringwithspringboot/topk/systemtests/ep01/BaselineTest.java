package com.engineeringwithspringboot.topk.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 1: the source's high-level design, end to end. Views go in through the gateway to view-ingest and the
 * {@code views} topic; counter-service adds each one to its (video, hour) row as it reads it; a reader's top K goes
 * through the gateway to topk-service, which asks counter-service, which sums the hour rows of the window. Exact,
 * and every window is its own calendar hour, day or month (tumbling), plus all time.
 */
class BaselineTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.COUNTER, "counter.ingest", "per-view")
                .set(Service.COUNTER, "counter.offsets", "kafka")
                .set(Service.COUNTER, "counter.windows", "hour-rows")
                .set(Service.COUNTER, "counter.rolling-hour", "tumbling")
                .set(Service.COUNTER, "counter.dedupe", "none")
                .set(Service.INGEST, "ingest.requests", "independent")
                .set(Service.TOPK, "topk.reads", "on-demand");
    }

    @Test
    void everyWindowsTopKIsExact() {
        // The clock is at 2026-12-01 00:30: the last hour is 23:00-24:00 on Nov 30, the last day Nov 30, the last
        // month November. Each video's views fall in a different set of windows.
        send(views("v-alpha", 9, Instant.parse("2026-11-30T23:59:59Z")));     // last second of the hour
        send(views("v-golf", 5, Instant.parse("2026-11-30T23:00:00Z")));      // first second of the hour
        send(views("v-bravo", 7, Instant.parse("2026-11-30T23:10:00Z")));
        send(views("v-charlie", 12, Instant.parse("2026-11-30T10:00:00Z")));  // the day, not the hour
        send(views("v-delta", 15, Instant.parse("2026-11-12T08:00:00Z")));    // the month, not the day
        send(views("v-echo", 20, Instant.parse("2026-10-31T23:59:59Z")));     // all time only
        send(views("v-foxtrot", 30, Instant.parse("2026-12-01T00:00:00Z")));  // this hour: in no closed window yet
        counter.awaitApplied();

        var now = clock.instant();
        for (var window : List.of("hour", "day", "month", "all-time")) {
            assertThat(api.top(window, 5)).as(window).isEqualTo(truth.top(window, now, 5));
        }
        assertThat(api.top("hour", 3)).extracting(r -> r.videoId()).containsExactly("v-alpha", "v-bravo", "v-golf");
        assertThat(api.top("all-time", 1)).extracting(r -> r.videoId()).containsExactly("v-foxtrot");
    }

    @Test
    void kIsBoundedAndWindowsAreNamed() {
        assertThat(api.topK("hour", 1001).status()).isEqualTo(400);
        assertThat(api.topK("hour", 0).status()).isEqualTo(400);
        assertThat(api.topK("week", 5).status()).isEqualTo(400);
    }
}
