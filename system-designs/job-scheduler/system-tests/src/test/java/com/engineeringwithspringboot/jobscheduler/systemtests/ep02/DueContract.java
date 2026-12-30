package com.engineeringwithspringboot.jobscheduler.systemtests.ep02;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Job;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.JobSchedule;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Planner;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SimulatedTime;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Episode 2: 2,000 recurring jobs, three of them due. What does a poll read? */
abstract class DueContract extends SimulatedTime {

    /** schedule.due */
    abstract String due();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.SCHEDULE, "schedule.due", due()).set(Service.SCHEDULE, "schedule.shards", 1)
                .set(Service.SCHEDULE, "schedule.dispatch", "look-ahead");          // the poll has to find them
    }

    @Test
    void aPollReadsWhatIsDueNotWhatThereIs() {
        var planner = system.bean(Node.SCHEDULE, Planner.class);
        atOnce(IntStream.range(0, 2_000).boxed().toList(), i -> planner.created(new Job("yearly-" + i, "somebody",
                "send-email", "{}", new JobSchedule(null, "0 0 0 1 7 *", "UTC"), clock.instant())));
        for (int minute = 1; minute <= 3; minute++) {
            api.at("ada", "send-email", "soon", clock.instant().plus(Duration.ofMinutes(minute)));
        }

        long before = itemsRead();
        tick();
        long read = itemsRead() - before;
        System.out.printf("episode 2, %s: %d items read to find 3 runs among 2,003 jobs%n", due(), read);
        assertThat(sent.messages()).hasSize(3);
        assertThat(read).as("items read").isLessThanOrEqualTo(3 * 2);                // each run, and its job
    }

    /** Not the episode's point, but both options have to get this right. */
    @Test
    void aRecurringJobGoesOn() {
        var job = api.cron("bob", "send-email", "minutely", "* * * * *", "UTC");
        pass(Duration.ofMinutes(12));
        assertThat(sent.of(job).stream().map(m -> m.due()).distinct()).hasSizeGreaterThanOrEqualTo(12);
    }

    private long itemsRead() {
        return meter().cost("Query runs").items() + meter().cost("Scan jobs").items()
                + meter().cost("BatchGetItem jobs").items();
    }
}
