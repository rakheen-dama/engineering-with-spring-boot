package com.engineeringwithspringboot.strava.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.systemtests.support.Api;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 1: the source's first design, end to end. The phone asks the server to start an activity, sends every GPS
 * point as it comes, and says when it's over; a friend finds the run in the feed and opens it. With a good network and
 * no pauses, all of it is right. Every later episode takes one of those away, or adds people.
 */
class BaselineTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.PHONE, "phone.recording", "online")
                .set(Service.PHONE, "phone.sync", "append")
                .set(Service.ACTIVITY, "activity.stats", "endpoints")
                .set(Service.ACTIVITY, "activity.feed", "offset")
                .set(Service.ACTIVITY, "activity.routes", "rows")
                .set(Service.LEADERBOARD, "leaderboard.read", "query");
    }

    @Test
    void aFriendFindsTheRunAndOpensIt() {
        api.athlete("ada", "ZA");
        api.athlete("ben", "ZA");
        api.athlete("eve", "ZA");
        api.friends("ada", "ben");
        var run = Course.run(1).points(361, EVERY_5_SECONDS, start());        // 30 minutes

        var phone = phone("ada");
        phone.start("RUN", false, start());
        run.forEach(phone::gps);
        phone.stop(run.getLast().at());
        assertThat(phone.sync()).as("saved").isTrue();

        var inFeed = api.feed("ben", "FRIENDS", null, 20).activities();
        assertThat(inFeed).singleElement().satisfies(a -> {
            assertThat(a.athleteId()).isEqualTo("ada");
            assertThat(a.distanceMeters()).isEqualTo(metres(run));
        });
        var opened = api.detail("ben", "ada", inFeed.getFirst().activityId());
        assertThat(opened.route()).as("the route Ben sees").isEqualTo(run);
        assertThat(opened.movingSeconds()).isEqualTo(30 * 60);
        assertThat(api.open("eve", "ada", inFeed.getFirst().activityId()).status()).as("a stranger").isEqualTo(404);
        eventually("the leaderboard", () -> api.top("RUN", "world", "all-time", 10),
                List.of(new Api.Entry("ada", metres(run))));

        System.out.printf("baseline: %d points, %d requests, %d m%n", run.size(), phone.requests(), metres(run));
    }
}
