package com.engineeringwithspringboot.strava.systemtests.ep11b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.systemtests.support.Events;
import com.engineeringwithspringboot.strava.systemtests.support.Redis;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/**
 * Episode 11b: what happens to an athlete's total when things go as they do: every event is delivered twice, a run is
 * corrected to a ride, an activity is deleted, Redis loses its memory. It must be what their activities add up to.
 */
abstract class BoardUpdatesContract extends SystemTest {

    /** leaderboard.apply */
    abstract String apply();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.LEADERBOARD, "leaderboard.apply", apply());
    }

    @Test
    void anEventDeliveredTwiceCountsOnce() {
        int metres = twoRuns("ada").metres;
        new Events(system).deliverAllAgain();
        new Events(system).awaitApplied();
        assertThat(total("RUN", "ada")).as("Ada's metres").isEqualTo(metres);
    }

    @Test
    void aRunCorrectedToARideMovesToTheRides() {
        var runs = twoRuns("bea");
        api.changeType("bea", runs.second, "RIDE");
        new Events(system).awaitApplied();
        assertThat(total("RUN", "bea")).as("Bea's running metres").isEqualTo(runs.metres - runs.secondMetres);
        assertThat(total("RIDE", "bea")).as("Bea's riding metres").isEqualTo(runs.secondMetres);
    }

    @Test
    void aDeletedRunIsTakenOff() {
        var runs = twoRuns("cal");
        api.delete("cal", runs.second);
        new Events(system).awaitApplied();
        assertThat(total("RUN", "cal")).as("Cal's metres").isEqualTo(runs.metres - runs.secondMetres);
    }

    @Test
    void theBoardsComeBackWhenRedisLosesItsMemory() {
        int metres = twoRuns("dee").metres;
        assertThat(Redis.forget(system.boardPrefix())).as("keys Redis lost").isPositive();
        eventually("Dee's metres", () -> total("RUN", "dee"), (long) metres);
    }

    private record TwoRuns(UUID second, int secondMetres, int metres) {
    }

    private TwoRuns twoRuns(String athlete) {
        api.athlete(athlete, "ZA");
        var first = Course.run(1).points(61, EVERY_5_SECONDS, start());
        var second = Course.run(2).points(121, EVERY_5_SECONDS, start().plusSeconds(7200));
        api.save(athlete, "RUN", first, first.getLast().at());
        var id = api.save(athlete, "RUN", second, second.getLast().at());
        new Events(system).awaitApplied();
        int metres = metres(first) + metres(second);
        assertThat(total("RUN", athlete)).as("%s's metres before", athlete).isEqualTo(metres);
        return new TwoRuns(id, metres(second), metres);
    }

    /** From the athlete's own place on the all-time board; 0 if they aren't on it. */
    private long total(String type, String athlete) {
        var place = api.call(HttpMethod.GET, athlete, "/v1/leaderboards/" + type + "/athletes/" + athlete, null);
        return place.status() == 404 ? 0 : place.ok().get("metres").asLong();
    }
}
