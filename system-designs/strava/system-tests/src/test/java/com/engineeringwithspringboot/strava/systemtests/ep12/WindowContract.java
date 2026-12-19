package com.engineeringwithspringboot.strava.systemtests.ep12;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.systemtests.support.Activities;
import com.engineeringwithspringboot.strava.systemtests.support.Events;
import com.engineeringwithspringboot.strava.systemtests.support.Redis;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Episode 12: the week's board of a country, over 300 runs of the last ten days. It must be right, and reading it must
 * take Redis a handful of commands, not one per activity.
 */
abstract class WindowContract extends SystemTest {

    private static final LocalDate TODAY = LocalDate.parse("2026-12-08");
    private static final int READS = 20;

    private Activities activities;

    /** leaderboard.window */
    abstract String window();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.LEADERBOARD, "leaderboard.window", window());
    }

    @BeforeAll
    void threeHundredRuns() {
        activities = new Activities(api);
        activities.runs("a", 300, 40, 10, start());
        new Events(system).awaitApplied();
    }

    @Test
    void everyWindowIsRight() {
        for (var region : new String[] {"world", "ZA", "KE"}) {
            assertThat(api.top("RUN", region, "day", 10)).as("today, %s", region)
                    .isEqualTo(activities.top("RUN", region, TODAY, 1, 10));
            assertThat(api.top("RUN", region, "week", 10)).as("week, %s", region)
                    .isEqualTo(activities.top("RUN", region, TODAY, 7, 10));
            assertThat(api.top("RUN", region, "month", 10)).as("month, %s", region)
                    .isEqualTo(activities.top("RUN", region, TODAY, 30, 10));
        }
    }

    @Test
    void readingAWeekTakesAHandfulOfCommands() {
        long commands = Redis.commands();
        long bytes = Redis.bytesSent();
        for (int i = 0; i < READS; i++) {
            api.top("RUN", "ZA", "week", 10);
        }
        commands = Redis.commands() - commands;
        bytes = Redis.bytesSent() - bytes;
        System.out.printf("%s: %.1f commands and %d bytes from Redis per read%n", window(),
                (double) commands / READS, bytes / READS);
        assertThat(commands).as("Redis commands for %d reads", READS).isBetween((long) READS, READS * 5L);
    }

    /** Run on Friday without a network, uploaded on Tuesday: it counts for Friday, and leaves the week with it. */
    @Test
    void aLateUploadCountsOnTheDayItWasRun() {
        api.athlete("eli", "NL");
        activities.save("eli", "NL", "RIDE", 60, start().minus(Duration.ofDays(4)));
        new Events(system).awaitApplied();
        assertThat(api.top("RIDE", "NL", "day", 10)).as("today").isEmpty();
        assertThat(api.top("RIDE", "NL", "week", 10)).as("this week")
                .isEqualTo(activities.top("RIDE", "NL", TODAY, 7, 10)).hasSize(1);
        clock.advance(Duration.ofDays(3));
        try {
            assertThat(api.top("RIDE", "NL", "week", 10)).as("three days later").isEmpty();
        } finally {
            clock.set(start());
        }
    }
}
