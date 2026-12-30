package com.engineeringwithspringboot.jobscheduler.systemtests.ep02b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Job;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.JobSchedule;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Planner;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Api;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SimulatedTime;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Episode 2b: Ada has five runs, and wants to know how they are doing. */
abstract class UserRunsContract extends SimulatedTime {

    private int others;

    /** schedule.by-user */
    abstract String byUser();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.SCHEDULE, "schedule.by-user", byUser());
    }

    @Test
    void otherPeoplesRunsDoNotMakeMineSlower() {
        jobs("ada", 5);
        others(200);
        double few = unitsToLookUp();
        others(2_000);
        double many = unitsToLookUp();
        System.out.printf("episode 2b, %s: %.1f read units among 205 runs, %.1f among 2,205%n", byUser(), few, many);
        assertThat(many).as("read units").isLessThanOrEqualTo(few);
    }

    @Test
    void theLatestFirstPageByPage() {
        jobs("bob", 7);
        others(50);
        var paged = new ArrayList<Api.Run>();
        var page = api.runs("bob", "size=3");
        paged.addAll(page.runs());
        while (page.next() != null) {
            page = api.runs("bob", "size=3&before=" + page.next());
            paged.addAll(page.runs());
        }
        assertThat(paged).hasSize(7).doesNotHaveDuplicates()
                .isSortedAccordingTo(Comparator.comparing(Api.Run::due).reversed());
        assertThat(api.runs("bob", "status=PENDING&size=3").runs()).hasSize(3);
        assertThat(api.runs("bob", "status=FAILED").runs()).isEmpty();
    }

    private double unitsToLookUp() {
        double before = units();
        assertThat(api.runs("ada", "size=20").runs()).hasSize(5);
        return units() - before;
    }

    private double units() {
        return meter().cost("Query runs").units() + meter().cost("Scan runs").units();
    }

    private void others(int n) {
        atOnce(IntStream.range(others, others += n).boxed().toList(), i -> jobs("other-" + i, 1));
    }

    private void jobs(String user, int n) {
        var planner = system.bean(Node.SCHEDULE, Planner.class);
        for (int i = 0; i < n; i++) {
            planner.created(new Job(user + "-job-" + i, user, "send-email", "{}",
                    new JobSchedule(clock.instant().plus(Duration.ofHours(1 + i)), null, null), clock.instant()));
        }
    }
}
