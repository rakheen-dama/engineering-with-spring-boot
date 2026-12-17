package com.engineeringwithspringboot.topk.systemtests.ep06;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.topk.systemtests.support.View;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 6: a view counts in the hour it happened, however late it is read. counter-service is down from 09:55 to
 * 10:03 (a deploy, a crash): view-ingest keeps taking views, Kafka keeps them, and counter-service reads them at
 * 10:03. The 09:00 hour must still hold them.
 */
abstract class EventTimeContract extends SystemTest {

    /** counter.time */
    abstract String time();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.COUNTER, "counter.time", time())
                .set(Service.TOPK, "topk.reads", "on-demand");
    }

    @Override
    protected Instant start() {
        return Instant.parse("2026-12-01T09:50:00Z");
    }

    @Test
    void viewsReadAfterAnOutageCountInTheHourTheyHappened() {
        send(views("v-earlier", 10, Instant.parse("2026-12-01T09:20:00Z")));
        counter.awaitApplied();

        system.stop(Service.COUNTER);
        var outage = new ArrayList<View>();
        for (int minute = 55; minute < 60; minute++) {
            outage.addAll(views("v-outage", 12, Instant.parse("2026-12-01T09:%d:30Z".formatted(minute))));
        }
        clock.set(Instant.parse("2026-12-01T09:59:59Z"));
        send(outage);

        clock.set(Instant.parse("2026-12-01T10:03:00Z"));
        system.start(Service.COUNTER);
        counter.awaitApplied();

        var expected = truth.top("hour", clock.instant(), 5);
        assertThat(expected).extracting(r -> r.videoId()).containsExactly("v-outage", "v-earlier");
        for (var window : List.of("hour", "all-time")) {
            assertThat(api.top(window, 5)).as("%s (09:00-10:00 for the hour)", window)
                    .isEqualTo(truth.top(window, clock.instant(), 5));
        }
    }
}
