package com.engineeringwithspringboot.jobscheduler.systemtests.ep06;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Api;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Sent;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SimulatedTime;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Episode 6: no watcher from eight until five past eleven. What becomes of the runs that were due? */
abstract class CatchUpContract extends SimulatedTime {

    private static final Instant BACK = EIGHT.plus(Duration.ofMinutes(185));

    /** schedule.catch-up */
    abstract String catchUp();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.SCHEDULE, "schedule.catch-up", catchUp());
    }

    @Test
    void whatWasDueStillHappensAndRecurringJobsGoOn() {
        tick();
        var half = api.at("ada", "send-email", "8:30", EIGHT.plus(Duration.ofMinutes(30)));
        var ten = api.at("ada", "send-email", "10:30", EIGHT.plus(Duration.ofMinutes(150)));
        var everyMinute = api.cron("bob", "send-email", "minutely", "* * * * *", "UTC");
        int before = sent.of(everyMinute).size();                            // handed over ahead, by whoever created it

        clock.set(BACK);
        tick();

        assertThat(List.of(half, ten)).as("one-off jobs").allSatisfy(job -> assertThat(sent.of(job)).hasSize(1));
        var dues = sent.of(everyMinute).stream().skip(before).map(Sent.Message::due).sorted().toList();
        assertThat(dues.stream().filter(due -> !due.isAfter(BACK))).as("one run for the three hours, the latest")
                .containsExactly(BACK);
        assertThat(dues.stream().filter(due -> due.isAfter(BACK))).as("and on it goes")
                .startsWith(BACK.plusSeconds(60), BACK.plusSeconds(120));
        assertThat(api.runs("bob").stream().filter(run -> run.status().equals("MISSED")).map(Api.Run::due))
                .containsExactly(EIGHT.plus(Duration.ofMinutes(before + 1)));
    }
}
