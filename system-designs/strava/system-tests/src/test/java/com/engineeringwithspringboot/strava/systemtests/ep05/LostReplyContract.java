package com.engineeringwithspringboot.strava.systemtests.ep05;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.systemtests.support.Api;
import com.engineeringwithspringboot.strava.systemtests.support.LoseReplies;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 5: the phone saves a run in four requests of points and one to finish, and the first reply to every kind of
 * request gets lost on the way back. The phone sends those again. There must be one activity, as long as the run, and
 * counted once; and the phone may throw its copy away only then.
 */
abstract class LostReplyContract extends SystemTest {

    private final LoseReplies replies = new LoseReplies();

    /** phone.sync */
    abstract String sync();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.PHONE, "phone.sync", sync()).set(Service.PHONE, "phone.chunk-points", 100)
                .bean(Service.PHONE, replies);
    }

    @Test
    void aRunIsSavedOnceHoweverOftenItIsSent() throws IOException {
        api.athlete("ada", "ZA");
        var run = Course.run(1).points(361, EVERY_5_SECONDS, start());
        var phone = phone("ada");
        phone.start("RUN", false, start());
        run.forEach(phone::gps);
        phone.stop(run.getLast().at());
        assertThat(phone.sync()).as("saved in the end").isTrue();
        assertThat(replies.lost()).as("replies lost").isPositive();

        var activities = api.feed("ada", "USER", null, 20).activities();
        System.out.printf("%s: %d replies lost, %d requests, %d m saved of a run of %d m%n", sync(), replies.lost(),
                phone.requests(), activities.getFirst().distanceMeters(), metres(run));
        assertThat(activities).hasSize(1);
        var saved = api.detail("ada", "ada", activities.getFirst().activityId()).route();
        assertThat(saved.size()).as("points saved").isEqualTo(run.size());
        assertThat(saved).as("the saved route").isEqualTo(run);
        eventually("the leaderboard", () -> api.top("RUN", "world", "all-time", 10),
                List.of(new Api.Entry("ada", metres(run))));
        try (var files = Files.list(system.phoneStorage())) {
            assertThat(files).as("journals left on the phone").isEmpty();
        }
    }
}
