package com.engineeringwithspringboot.strava.systemtests.ep10;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.systemtests.support.Api;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 10: leaderboard-service is down for a while, and people go on running. Saving must work as always, and once
 * the leaderboard is back it must count what it missed.
 */
abstract class LeaderboardDownContract extends SystemTest {

    /** activity.publish */
    abstract String publish();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.ACTIVITY, "activity.publish", publish());
    }

    @Test
    void runsSavedDuringAnOutageAreCountedAfterIt() {
        api.athlete("ada", "ZA");
        var first = Course.run(1).points(121, EVERY_5_SECONDS, start());
        var second = Course.run(2).points(121, EVERY_5_SECONDS, start().plusSeconds(7200));
        api.save("ada", "RUN", first, first.getLast().at());
        eventually("before", () -> api.top("RUN", "world", "all-time", 10),
                List.of(new Api.Entry("ada", metres(first))));

        system.stop(Service.LEADERBOARD);
        api.save("ada", "RUN", second, second.getLast().at());
        assertThat(api.feed("ada", "USER", null, 10).activities()).as("saved during the outage").hasSize(2);
        system.start(Service.LEADERBOARD);

        eventually("after", () -> api.top("RUN", "world", "all-time", 10),
                List.of(new Api.Entry("ada", metres(first) + metres(second))));
    }
}
