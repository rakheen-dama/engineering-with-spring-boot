package com.engineeringwithspringboot.strava.systemtests.ep11;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.leaderboard.read.NightlyTotals;
import com.engineeringwithspringboot.strava.leaderboard.read.Totals;
import com.engineeringwithspringboot.strava.systemtests.support.Activities;
import com.engineeringwithspringboot.strava.systemtests.support.Events;
import com.engineeringwithspringboot.strava.systemtests.support.RowsRead;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.sql.SQLException;
import java.time.Duration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Episode 11: the all-time top ten over 300 activities of 30 athletes. Reading it must cost about the ten rows it
 * shows, however many activities there are; and a run that was just saved must be on it within seconds.
 */
abstract class LeaderboardReadContract extends SystemTest {

    private static final int READS = 20;
    private static final int K = 10;

    private Activities activities;

    /** leaderboard.read */
    abstract String read();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.LEADERBOARD, "leaderboard.read", read());
    }

    @BeforeAll
    void threeHundredActivities() {
        activities = new Activities(api);
        activities.runs("a", 300, 30, 10, start());
        new Events(system).awaitApplied();
        if (system.bean(Service.LEADERBOARD, Totals.class) instanceof NightlyTotals job) {
            job.run();                                                  // last night
        }
    }

    @Test
    void readingTheTopTenReadsAboutTenRows() throws SQLException {
        long before = RowsRead.byLeaderboard(system);
        for (int i = 0; i < READS; i++) {
            assertThat(api.top("RUN", "world", "all-time", K))
                    .isEqualTo(activities.top("RUN", "world", null, 0, K));
        }
        long rows = RowsRead.byLeaderboard(system) - before;
        System.out.printf("%s: %d rows read for %d reads of the top %d%n", read(), rows, READS, K);
        assertThat(rows).as("rows read for %d reads of the top %d", READS, K).isLessThanOrEqualTo(READS * K);
    }

    @Test
    void aNewRunIsOnTheBoardWithinSeconds() {
        api.athlete("zoe", "NL");
        activities.save("zoe", "NL", "RUN", 400, start().minus(Duration.ofHours(1)));
        eventually("the top ten with Zoe's run", () -> api.top("RUN", "world", "all-time", K),
                activities.top("RUN", "world", null, 0, K));
        assertThat(api.top("RUN", "NL", "all-time", K)).as("and in her country").hasSize(1);
    }
}
