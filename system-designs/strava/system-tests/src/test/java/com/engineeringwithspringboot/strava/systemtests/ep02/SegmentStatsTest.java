package com.engineeringwithspringboot.strava.systemtests.ep02;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.phone.Course;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Only what lies between a start and the next pause counts. */
class SegmentStatsTest extends PauseContract {

    @Override
    String stats() {
        return "segments";
    }

    /**
     * A real clock doesn't start on the second. Points are stored to the millisecond; if the state log were finer, the
     * first point after each start would seem to come before it, and its stretch would be missing.
     */
    @Test
    void theFirstStretchAfterEachStartCounts() {
        api.athlete("bea", "ZA");
        var started = start().plusNanos(508_136_461);
        var first = Course.ride(3).points(6, Duration.ofSeconds(2), started);
        var resumed = first.getLast().at().plus(Duration.ofMinutes(1));
        var second = Course.ride(4).points(6, Duration.ofSeconds(2), resumed);
        var phone = phone("bea");
        phone.start("RIDE", false, started);
        first.forEach(phone::gps);
        phone.pause(first.getLast().at());
        phone.resume(resumed);
        second.forEach(phone::gps);
        phone.stop(second.getLast().at());
        assertThat(phone.sync()).isTrue();

        assertThat(api.feed("bea", "USER", null, 1).activities().getFirst().distanceMeters())
                .isCloseTo(metres(first) + metres(second), org.assertj.core.data.Offset.offset(1));
    }
}
