package com.engineeringwithspringboot.jobscheduler.systemtests.ep12b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Job;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.JobSchedule;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.JobSchedule.Overlap;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Planner;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Sent;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SimulatedTime;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Episode 12b: jobs for the full hour that may start up to a quarter of an hour later. */
abstract class SpreadContract extends SimulatedTime {

    private static final int JOBS = 1_000;
    private static final Duration WINDOW = Duration.ofMinutes(15);
    /** 1,000 in 900 seconds is about one a second. By chance some get more, but ten would be very rare. */
    private static final long MOST_IN_A_SECOND = 10;

    /** schedule.spread */
    abstract String spread();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.SCHEDULE, "schedule.spread", spread());
    }

    @Test
    void theyDoNotAllStartAtOnce() {
        var planner = system.bean(Node.SCHEDULE, Planner.class);
        var hour = clock.instant().truncatedTo(ChronoUnit.HOURS).plus(1, ChronoUnit.HOURS);
        atOnce(IntStream.range(0, JOBS).boxed().toList(), i -> planner.created(new Job(UUID.randomUUID().toString(),
                "crowd", "send-email", "{}", new JobSchedule(hour, null, null, Overlap.ALLOW, WINDOW),
                clock.instant())));
        minuteByMinute(Duration.between(clock.instant(), hour.plus(WINDOW)));

        var first = sent.messages().stream().filter(m -> m.due().isBefore(hour.plus(WINDOW))).toList();
        var busiest = first.stream().collect(Collectors.groupingBy(Sent.Message::due, Collectors.counting())).values()
                .stream().mapToLong(Long::longValue).max().orElse(0);
        System.out.printf("episode 12b, %s: %d runs, at most %d in one second%n", spread(), first.size(), busiest);
        assertThat(first).hasSize(JOBS).allSatisfy(m -> assertThat(m.due()).isAfterOrEqualTo(hour));
        assertThat(busiest).as("runs in the busiest second").isLessThanOrEqualTo(MOST_IN_A_SECOND);
    }

    /** The watcher dies between sending a run and marking it, and does it again. Is the next run still one run? */
    @Test
    void aJobRunsOnceAnHourAlsoAfterACrash() {
        var job = api.create("ada", "send-email", "hourly",
                Map.of("cron", "0 * * * *", "windowMinutes", WINDOW.toMinutes()));
        var from = clock.instant().truncatedTo(ChronoUnit.HOURS).plus(1, ChronoUnit.HOURS);
        while (sent.of(job).isEmpty()) {
            assertThat(clock.instant()).as("the first run was never sent").isBefore(from.plus(WINDOW));
            sent.dieAfterSending();                                                // until it was this job's run
            minuteByMinute(Duration.ofMinutes(1));
        }
        minuteByMinute(Duration.between(clock.instant(), from.plus(Duration.ofHours(3)).plus(WINDOW)));

        var perHour = sent.of(job).stream().map(Sent.Message::due).distinct()
                .collect(Collectors.groupingBy(due -> Duration.between(from, due).toHours(), Collectors.counting()));
        assertThat(perHour).as("runs by hour").isEqualTo(IntStream.range(0, 4).boxed()
                .collect(Collectors.toMap(hour -> (long) hour, hour -> 1L)));
    }

    private void minuteByMinute(Duration time) {
        for (long minutes = time.toMinutes(); minutes > 0; minutes--) {
            clock.advance(Duration.ofMinutes(1));
            tick();
        }
    }
}
