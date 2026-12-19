package com.engineeringwithspringboot.strava.systemtests.ep08b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.phone.Players;
import com.engineeringwithspringboot.strava.systemtests.support.Following;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 8b: a friend watches a runner on a map for ten minutes. A point comes every 5 s and takes up to 2 s to
 * arrive; the friend polls every 5 s, 2 s after a point is due. The runner runs evenly, so on the screen they must never
 * stand still for a second, nor move more than three times too far between two frames.
 */
abstract class PlaybackContract extends SystemTest {

    /** phone.playback */
    abstract String playback();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.PHONE, "phone.playback", playback()).set(Service.PHONE, "phone.playback-delay", "10s");
    }

    @Test
    void theRunnerMovesEvenly() {
        var screen = system.bean(Service.PHONE, Players.class).open();
        var seen = Following.watch(api, screen, "ada", start(), Duration.ofMinutes(10), EVERY_5_SECONDS,
                Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(2));

        System.out.printf("%s: longest freeze %.1f s, longest jump %.1f m (an even step is %.1f m)%n", playback(),
                seen.longestFreeze().toMillis() / 1000.0, seen.longestJumpMetres(), seen.steadyStepMetres());
        assertThat(seen.longestFreeze()).as("longest the runner stood still").isLessThan(Duration.ofSeconds(1));
        assertThat(seen.longestJumpMetres()).as("furthest between two frames, in metres")
                .isLessThan(3 * seen.steadyStepMetres());
    }
}
