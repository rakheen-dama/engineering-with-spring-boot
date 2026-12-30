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
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Episode 7b: one poll by one, two or three watchers at the same moment; 1,000 runs, 30 shards. */
@Tag("measurement")
class WatcherSweepTest {

    private static final List<Node> NODES = List.of(Node.SCHEDULE, Node.SCHEDULE_2, Node.SCHEDULE_3);
    private static final int RUNS = 1_000;

    @Test
    void sweep() throws IOException {
        var table = new Table("watchers", "option", "messages per run", "times each run is read", "runs sent by each");
        for (var option : List.of("all-read-all", "leased-shards")) {
            for (int n = 1; n <= NODES.size(); n++) {
                measure(table, option, NODES.subList(0, n));
            }
        }
        table.write("watchers");
    }

    private void measure(Table table, String option, List<Node> watchers) {
        var clock = new TestClock(Instant.parse("2026-12-30T08:00:00Z"));
        var builder = SystemUnderTest.builder().nodes(watchers.toArray(Node[]::new)).bean(Service.SCHEDULE, clock)
                .set(Service.SCHEDULE, "schedule.tick-every", "0s").set(Service.SCHEDULE, "schedule.shards", 30)
                .set(Service.SCHEDULE, "schedule.watchers", option);
        var sent = watchers.stream().map(watcher -> new Sent(clock)).toList();
        for (int i = 0; i < watchers.size(); i++) {
            builder.bean(watchers.get(i), sent.get(i));
        }
        try (var system = builder.start()) {
            for (int i = 0; i < 3; i++) {                                              // share the shards
                clock.advance(Duration.ofSeconds(5));
                watchers.forEach(watcher -> system.bean(watcher, Watcher.class).tick());
            }
            var due = clock.instant().plusSeconds(540);
            Runs.create(system, RUNS, clock.instant(), i -> due);
            clock.advance(Duration.ofMinutes(5));
            var together = new CyclicBarrier(watchers.size());
            try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
                watchers.forEach(watcher -> threads.submit(() -> {
                    together.await();
                    system.bean(watcher, Watcher.class).tick();
                    return null;
                }));
            }
            long messages = sent.stream().mapToLong(s -> s.messages().size()).sum();
            long read = watchers.stream().mapToLong(w -> system.bean(w, DynamoMeter.class).cost("Query runs").items())
                    .sum();
            table.row(watchers.size(), option, "%.2f".formatted((double) messages / RUNS),
                    "%.2f".formatted((double) read / RUNS), sent.stream().map(s -> s.messages().size()).toList());
        }
    }
}
