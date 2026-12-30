package com.engineeringwithspringboot.jobscheduler.systemtests.measure;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Sent;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.TestClock;
import com.engineeringwithspringboot.jobscheduler.schedule.aws.DynamoMeter;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Episode 7: write units on the busiest partition key, by the number of shards, scaled to 10,000 runs a second. */
@Tag("measurement")
class ShardSweepTest {

    private static final int RUNS = 5_000;
    private static final int PER_SECOND = 10_000;
    /** As episode 7's contract counts them: two for the transaction that creates it, then SENT, RUNNING, DONE. */
    private static final int UNITS_PER_RUN = 5;

    @Test
    void sweep() throws IOException {
        var table = new Table("shards", "predicted: 50,000 / shards", "measured, busiest key", "within 1,000 a second");
        for (int shards : List.of(1, 10, 50, 100, 200)) {
            var clock = new TestClock(Instant.parse("2026-12-30T08:00:00Z"));
            try (var system = SystemUnderTest.builder().nodes(Node.SCHEDULE).bean(Node.SCHEDULE, clock)
                    .bean(Node.SCHEDULE, new Sent(clock)).set(Service.SCHEDULE, "schedule.tick-every", "0s")
                    .set(Service.SCHEDULE, "schedule.shards", shards).start()) {
                var due = clock.instant().plusSeconds(1_800);
                Runs.create(system, RUNS, clock.instant(), i -> due);
                var writes = system.bean(Node.SCHEDULE, DynamoMeter.class).runWritesByPartitionKey().values();
                double busiest = writes.stream().mapToDouble(Double::doubleValue).max().orElseThrow();
                double share = busiest / writes.stream().mapToDouble(Double::doubleValue).sum();
                double units = share * UNITS_PER_RUN * PER_SECOND;
                table.row(shards, "%,d".formatted(UNITS_PER_RUN * PER_SECOND / shards), "%,.0f".formatted(units),
                        units <= 1_000 ? "yes" : "no");
            }
        }
        table.write("shards");
    }
}
