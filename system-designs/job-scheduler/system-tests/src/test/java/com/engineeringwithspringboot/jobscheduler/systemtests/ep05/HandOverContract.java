package com.engineeringwithspringboot.jobscheduler.systemtests.ep05;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SimulatedTime;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Episode 5: ten runs are handed over, and something goes wrong on the way. Every one has to reach the queue. */
abstract class HandOverContract extends SimulatedTime {

    /** schedule.hand-over */
    abstract String handOver();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.SCHEDULE, "schedule.hand-over", handOver()).set(Service.SCHEDULE, "schedule.shards", 1)
                .set(Service.SCHEDULE, "schedule.poll-every", "1m");
    }

    @Test
    void theWatcherDiesBeforeItSends() {
        var jobs = tenJobsBeyondTheHorizon();
        sent.dieBeforeSending();
        pass(Duration.ofMinutes(9));
        assertThat(neverSent(jobs)).as("runs that were never sent").isEmpty();
    }

    @Test
    void theWatcherDiesAfterItHasSent() {
        var jobs = tenJobsBeyondTheHorizon();
        sent.dieAfterSending();
        pass(Duration.ofMinutes(9));
        assertThat(neverSent(jobs)).as("runs that were never sent").isEmpty();
    }

    @Test
    void sqsTakesSevenOfTen() {
        var jobs = tenJobsBeyondTheHorizon();
        sent.refuse(3);
        pass(Duration.ofMinutes(9));
        assertThat(neverSent(jobs)).as("runs that were never sent").isEmpty();
    }

    /** Creating a job doesn't depend on SQS: the job is saved, and the watcher sends it when it can. */
    @Test
    void sqsIsDownWhenAJobIsCreated() {
        sent.down(true);
        try {
            var created = api.tryCreate("ada", Map.of("task", "send-email"));
            assertThat(created.status()).isEqualTo(201);
            sent.down(false);
            pass(Duration.ofMinutes(2));
            assertThat(neverSent(List.of(created.body().get("jobId").asString()))).isEmpty();
        } finally {
            sent.down(false);
        }
    }

    /** Due in eight minutes: a later poll will find all of them at once. */
    private List<String> tenJobsBeyondTheHorizon() {
        tick();
        var jobs = new ArrayList<String>();
        for (int i = 0; i < 10; i++) {
            jobs.add(api.at("ada", "send-email", "job", clock.instant().plus(Duration.ofMinutes(8))));
        }
        return jobs;
    }

    private List<String> neverSent(List<String> jobs) {
        return jobs.stream().filter(job -> sent.of(job).isEmpty()).toList();
    }
}
