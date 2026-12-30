package com.engineeringwithspringboot.jobscheduler.systemtests.ep07;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Job;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.JobSchedule;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Planner;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Queue;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SimulatedTime;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Episode 7: how much of the writing goes to one partition key? DynamoDB Local has no partitions and never throttles, so
 * this counts the write units each key got from the runs of one hour, and scales them to 10,000 runs a second.
 */
abstract class RunKeyContract extends SimulatedTime {

    private static final int RUNS = 4_000;
    private static final int REQUIRED_PER_SECOND = 10_000;
    /** https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/bp-partition-key-design.html */
    private static final int LIMIT = 1_000;

    /** schedule.run-key */
    abstract String runKey();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.SCHEDULE, "schedule.run-key", runKey()).set(Service.SCHEDULE, "schedule.shards", 100)
                .set(Service.SCHEDULE, "schedule.outcome-threads", 16)
                .set(Service.SCHEDULE, "schedule.dispatch", "look-ahead");
    }

    @Test
    void noPartitionKeyGetsMoreThanItCanTake() {
        var planner = system.bean(Node.SCHEDULE, Planner.class);
        var due = clock.instant().plus(Duration.ofMinutes(3));
        atOnce(IntStream.range(0, RUNS).boxed().toList(), i -> planner.created(new Job(UUID.randomUUID().toString(),
                "ada", "send-email", "{}", new JobSchedule(due, null, null), clock.instant())));
        tick();
        Queue.send(system.queue("outcomes"), Stream.of("RUNNING", "DONE").flatMap(status -> sent.runs().stream()
                .map(run -> "{\"runId\":\"%s\",\"status\":\"%s\",\"attempt\":1}".formatted(run, status))).toList());
        within(Duration.ofSeconds(60), "outcomes left", () -> Queue.messages(system.queue("outcomes")), 0);

        var writes = meter().runWritesByPartitionKey();
        double all = writes.values().stream().mapToDouble(Double::doubleValue).sum();
        double busiest = writes.values().stream().mapToDouble(Double::doubleValue).max().orElseThrow();
        double perSecond = busiest / RUNS * REQUIRED_PER_SECOND;
        System.out.printf("episode 7, %s: %.1f write units a run, on %d partition keys; the busiest would get %,.0f a "
                + "second%n", runKey(), all / RUNS, writes.size(), perSecond);
        assertThat(sent.runs()).hasSize(RUNS);
        assertThat(perSecond).as("write units a second on the busiest key").isLessThanOrEqualTo(LIMIT);
    }
}
