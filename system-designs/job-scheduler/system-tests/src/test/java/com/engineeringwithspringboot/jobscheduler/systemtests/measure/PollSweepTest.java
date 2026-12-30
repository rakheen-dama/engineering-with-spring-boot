package com.engineeringwithspringboot.jobscheduler.systemtests.measure;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Sent;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.TestClock;
import com.engineeringwithspringboot.jobscheduler.schedule.aws.DynamoMeter;
import com.engineeringwithspringboot.jobscheduler.schedule.watch.Watcher;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Episode 4: what does it cost to poll often? 3,000 runs, evenly over ten minutes; nobody looks ahead. */
@Tag("measurement")
class PollSweepTest {

    private static final int RUNS = 3_000;
    private static final int SECONDS = 600;
    private static final int SHARDS = 10;

    @Test
    void sweep() throws IOException {
        var table = new Table("poll every", "slack", "queries", "read units", "times each run is read", "latest start");
        for (int every : List.of(2, 10, 60, 300)) {
            measure(table, every, 60);
        }
        measure(table, 2, 20);
        table.write("poll");
    }

    private void measure(Table table, int every, int slack) {
        var start = Instant.parse("2026-12-30T08:00:00Z");
        var clock = new TestClock(start);
        var sent = new Sent(clock);
        try (var system = SystemUnderTest.builder().nodes(Node.SCHEDULE).bean(Node.SCHEDULE, clock)
                .bean(Node.SCHEDULE, sent).set(Service.SCHEDULE, "schedule.tick-every", "0s")
                .set(Service.SCHEDULE, "schedule.dispatch", "poll-and-run")
                .set(Service.SCHEDULE, "schedule.shards", SHARDS)
                .set(Service.SCHEDULE, "schedule.slack", slack + "s")
                .set(Service.SCHEDULE, "schedule.poll-every", every + "s").start()) {
            Runs.create(system, RUNS, start, i -> start.plusMillis(1_000L * SECONDS * i / RUNS));
            var watcher = system.bean(Node.SCHEDULE, Watcher.class);
            for (int second = 0; second <= SECONDS; second += every) {
                clock.set(start.plusSeconds(second));
                watcher.tick();
            }
            var cost = system.bean(Node.SCHEDULE, DynamoMeter.class).cost("Query runs");
            var late = sent.messages().stream().map(Sent.Message::late).max(Duration::compareTo).orElseThrow();
            table.row(every + " s", slack + " s", cost.requests(), "%,.0f".formatted(cost.units()),
                    "%.1f".formatted((double) cost.items() / RUNS), late.toSeconds() + " s");
        }
    }
}
