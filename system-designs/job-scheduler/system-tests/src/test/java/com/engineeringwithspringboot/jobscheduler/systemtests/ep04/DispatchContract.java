package com.engineeringwithspringboot.jobscheduler.systemtests.ep04;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Sent;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SimulatedTime;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Episode 4: polls every five minutes, and every run within two seconds of its time. A quarter of an hour. */
abstract class DispatchContract extends SimulatedTime {

    private static final Duration REQUIRED = Duration.ofSeconds(2);

    private record Expected(String job, Instant due) {
    }

    /** schedule.dispatch */
    abstract String dispatch();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.SCHEDULE, "schedule.dispatch", dispatch());
    }

    @Test
    void everyRunStartsWithinTwoSeconds() {
        tick();                                                          // the first poll
        clock.advance(Duration.ofSeconds(1));                            // and just after it, these jobs come in
        var expected = new ArrayList<Expected>();
        expected.add(new Expected(api.now("ada", "send-email", "now"), clock.instant()));
        for (int seconds : List.of(91, 631)) {
            var due = EIGHT.plusSeconds(seconds);
            expected.add(new Expected(api.at("ada", "send-email", "later", due), due));
        }
        var everyMinute = api.cron("ada", "send-email", "minutely", "* * * * *", "UTC");
        pass(Duration.ofMinutes(15));

        for (int minute = 1; minute <= 15; minute++) {
            expected.add(new Expected(everyMinute, EIGHT.plusSeconds(60 * minute)));
        }

        var worst = Duration.ZERO;
        var never = new ArrayList<Expected>();
        for (var run : expected) {
            var message = sent.of(run.job()).stream().filter(m -> m.due().equals(run.due())).findFirst();
            worst = max(worst, message.map(Sent.Message::late).orElse(Duration.ZERO));
            if (message.isEmpty()) {
                never.add(run);
            }
        }
        System.out.printf("episode 4, %s: of %d runs, %d never started; the latest of the others was %d s late%n",
                dispatch(), expected.size(), never.size(), worst.toSeconds());
        assertThat(worst).as("the latest start").isLessThanOrEqualTo(REQUIRED);
        assertThat(never).as("never started").isEmpty();
        assertThat(sent.messages()).as("none starts early")
                .allSatisfy(m -> assertThat(m.late()).isGreaterThanOrEqualTo(Duration.ZERO));
    }

    private static Duration max(Duration a, Duration b) {
        return a.compareTo(b) >= 0 ? a : b;
    }
}
