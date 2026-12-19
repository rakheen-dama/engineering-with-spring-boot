package com.engineeringwithspringboot.strava.systemtests.ep04;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.phone.recording.GpsPoint;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 4: half an hour's run, once through ten minutes without a network, and once with a phone that dies in the
 * middle and is opened again at once. The first must lose nothing, the second at most the last ten seconds.
 */
abstract class RecordingContract extends SystemTest {

    /** phone.recording */
    abstract String recording();

    /** phone.sync */
    abstract String sync();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.PHONE, "phone.recording", recording()).set(Service.PHONE, "phone.sync", sync());
    }

    @Test
    void tenMinutesWithoutNetworkLoseNothing() {
        api.athlete("ada", "ZA");
        var run = Course.run(1).points(361, EVERY_5_SECONDS, start());
        var phone = phone("ada");
        phone.start("RUN", false, start());
        run.subList(0, 120).forEach(phone::gps);
        phone.online(false);
        run.subList(120, 240).forEach(phone::gps);
        phone.online(true);
        run.subList(240, 361).forEach(phone::gps);
        phone.stop(run.getLast().at());
        phone.sync();

        var saved = savedRoute("ada");
        System.out.printf("%s: dead zone: %d of %d points saved, %d requests%n", recording(), saved.size(), run.size(),
                phone.requests());
        assertThat(saved.size()).as("points saved").isEqualTo(run.size());
        assertThat(saved).as("the saved route").isEqualTo(run);
    }

    @Test
    void aDeadBatteryLosesAtMostTenSeconds() {
        api.athlete("bea", "ZA");
        var run = Course.run(2).points(361, EVERY_5_SECONDS, start());
        var phone = phone("bea");
        phone.start("RUN", false, start());
        run.subList(0, 242).forEach(phone::gps);
        var died = run.get(241).at();
        phone.die();
        phone.reopen();
        run.subList(242, 361).forEach(phone::gps);
        phone.stop(run.getLast().at());
        phone.sync();

        var saved = savedRoute("bea");
        var lost = run.stream().filter(p -> !saved.contains(p)).toList();
        System.out.printf("%s: dead battery: %d of %d points lost%n", recording(), lost.size(), run.size());
        assertThat(lost.size()).as("points lost").isLessThanOrEqualTo(2);
        assertThat(lost).as("lost points are from the last 10 s before the phone died at %s", died)
                .allMatch(p -> p.at().isAfter(died.minus(Duration.ofSeconds(10))) && !p.at().isAfter(died));
    }

    /** Of the athlete's one activity; empty if nothing was saved. */
    final List<GpsPoint> savedRoute(String athlete) {
        return api.feed(athlete, "USER", null, 1).activities().stream().findFirst()
                .map(a -> api.detail(athlete, athlete, a.activityId()).route()).orElse(List.of());
    }
}
