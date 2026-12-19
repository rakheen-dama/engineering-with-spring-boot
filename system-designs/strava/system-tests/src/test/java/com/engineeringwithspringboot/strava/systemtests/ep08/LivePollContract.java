package com.engineeringwithspringboot.strava.systemtests.ep08;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.phone.recording.GpsPoint;
import com.engineeringwithspringboot.strava.systemtests.support.Api;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

/**
 * Episode 8: Ben follows Ada's half-hour run, polling as often as her phone reports. He must end up with her whole
 * route, and the polls together must not bring much more than that (10% at most).
 */
abstract class LivePollContract extends SystemTest {

    /** live.poll */
    abstract String poll();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.LIVE, "live.poll", poll());
    }

    @Test
    void followingARunBringsEachPointOnce() {
        api.athlete("ada", "ZA");
        api.athlete("ben", "ZA");
        api.friends("ada", "ben");
        var run = Course.run(1).points(361, EVERY_5_SECONDS, start());
        var phone = phone("ada");
        phone.start("RUN", true, start());
        eventually("Ben may follow", () -> api.live("ben", "ada", null) != null, true);

        var received = new ArrayList<GpsPoint>();
        Api.Live last = null;
        for (var fix : run) {
            phone.gps(fix);
            last = api.live("ben", "ada", last);
            received.addAll(last.points());
        }
        System.out.printf("%s: %d points recorded, %d sent to the friend%n", poll(), run.size(), received.size());
        assertThat(received.stream().distinct()).as("the route Ben drew").containsExactlyElementsOf(run);
        assertThat(last.distanceMeters()).as("the distance Ben sees").isEqualTo(metres(run));
        assertThat(api.live("eve", "ada", null)).as("a stranger sees nothing").isNull();
        assertThat(received.size()).as("points sent to Ben").isLessThanOrEqualTo(run.size() * 11 / 10);
    }
}
