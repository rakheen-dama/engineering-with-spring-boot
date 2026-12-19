package com.engineeringwithspringboot.strava.systemtests.ep09;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Test;

/**
 * Episode 9: Ada shares her half-hour run while live-service is down from minute 10 to minute 15. Her friends may miss
 * those minutes; the saved run may not. And once it's back, they follow on as if nothing had happened.
 */
abstract class LiveDownContract extends SystemTest {

    /** activity.route-source */
    abstract String routeSource();

    /** phone.upload-route: with route-source=live there is no point in uploading what the server has already. */
    abstract String uploadRoute();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.ACTIVITY, "activity.route-source", routeSource())
                .set(Service.PHONE, "phone.upload-route", uploadRoute());
    }

    @Test
    void theSavedRunIsWholeAlthoughLiveWasDown() {
        api.athlete("ada", "ZA");
        api.athlete("ben", "ZA");
        api.friends("ada", "ben");
        var run = Course.run(1).points(361, EVERY_5_SECONDS, start());
        var phone = phone("ada");
        phone.start("RUN", true, start());
        run.subList(0, 120).forEach(phone::gps);
        system.stop(Service.LIVE);
        run.subList(120, 180).forEach(phone::gps);
        system.start(Service.LIVE);
        eventually("Ben follows again", () -> api.live("ben", "ada", null) != null, true);
        run.subList(180, 361).forEach(phone::gps);
        var seen = api.live("ben", "ada", null);
        phone.stop(run.getLast().at());
        assertThat(phone.sync()).as("saved").isTrue();

        var saved = api.detail("ada", "ada", api.feed("ada", "USER", null, 1).activities().getFirst().activityId());
        System.out.printf("%s: friends saw %d of %d points, %d were saved%n", routeSource(), seen.points().size(),
                run.size(), saved.route().size());
        assertThat(seen.points()).as("what friends could follow").contains(run.get(119), run.get(180), run.get(360))
                .doesNotContain(run.get(150));
        assertThat(saved.route().size()).as("points saved").isEqualTo(run.size());
        assertThat(saved.route()).as("the saved route").isEqualTo(run);
        assertThat(saved.distanceMeters()).isEqualTo(metres(run));
    }
}
