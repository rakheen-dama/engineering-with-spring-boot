package com.engineeringwithspringboot.jobscheduler.systemtests.ep06;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.schedule.handover.HandOver;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.JobStore;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.Run;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunStore;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Sent;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SimulatedTime;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Two watchers catch up on the same shard, one after losing its lease. It has just written the latest missed run, after
 * the other's query, and dies. The other one must send it: its next poll begins after it.
 */
class TakenOverTest extends SimulatedTime {

    @Test
    void theOtherOneFinishesWhatItFinds() {
        tick();
        var job = api.cron("ada", "send-email", "hourly", "0 * * * *", "UTC");
        var nine = EIGHT.plus(Duration.ofHours(1));
        var eleven = EIGHT.plus(Duration.ofHours(3));
        clock.set(eleven.plus(Duration.ofMinutes(5)));
        var definition = system.bean(Node.SCHEDULE, JobStore.class).find(job);
        system.bean(Node.SCHEDULE, RunStore.class).putIfAbsent(Run.of(definition, eleven, null));

        // What the other one's query returned: the run of nine o'clock, and not yet that of eleven.
        system.bean(Node.SCHEDULE, HandOver.class).handOver(List.of(Run.of(definition, nine, null)), clock.instant());

        assertThat(sent.of(job)).extracting(Sent.Message::due).containsExactly(eleven);
        assertThat(system.bean(Node.SCHEDULE, RunStore.class).isPending(
                Run.of(definition, eleven.plus(Duration.ofHours(1)), null))).as("the next run").isTrue();
    }
}
