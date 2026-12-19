package com.engineeringwithspringboot.strava.systemtests.ep02;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.systemtests.support.Api;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.time.Duration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Episode 2: ten minutes' run, a pause of fifteen in which the athlete takes a bus to a place two kilometres away, and
 * ten more minutes from there. The activity is twenty minutes long and as far as was run.
 */
abstract class PauseContract extends SystemTest {

    private Api.Detail saved;
    private int run;
    private int onTheScreen;

    /** activity.stats */
    abstract String stats();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.ACTIVITY, "activity.stats", stats());
    }

    @BeforeAll
    void runPauseRun() {
        api.athlete("ada", "ZA");
        var first = Course.run(1).points(121, EVERY_5_SECONDS, start());
        var paused = first.getLast().at();
        var resumed = paused.plus(Duration.ofMinutes(15));
        var second = new Course(first.getLast().lat() - 0.018, first.getLast().lon(), 3, 2, 2)
                .points(121, EVERY_5_SECONDS, resumed);

        var phone = phone("ada");
        phone.start("RUN", false, start());
        first.forEach(phone::gps);
        phone.pause(paused);
        phone.resume(resumed);
        second.forEach(phone::gps);
        onTheScreen = phone.current().orElseThrow().distanceMeters();
        phone.stop(second.getLast().at());
        assertThat(phone.sync()).isTrue();

        run = metres(first) + metres(second);
        saved = api.detail("ada", "ada", api.feed("ada", "USER", null, 1).activities().getFirst().activityId());
    }

    @Test
    void timeLeavesThePauseOut() {
        assertThat(saved.movingSeconds()).as("seconds in motion").isEqualTo(20 * 60);
        assertThat(saved.elapsedSeconds()).as("seconds from start to end").isEqualTo(35 * 60);
    }

    @Test
    void distanceLeavesTheBusOut() {
        assertThat(saved.distanceMeters()).as("metres").isCloseTo(run, org.assertj.core.data.Offset.offset(1));
        assertThat(saved.distanceMeters()).as("what the phone showed").isEqualTo(onTheScreen);
    }
}
