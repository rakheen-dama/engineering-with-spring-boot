package com.engineeringwithspringboot.strava.systemtests.support;

import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.strava.phone.Phone;
import com.engineeringwithspringboot.strava.phone.Phones;
import com.engineeringwithspringboot.strava.phone.live.LiveChannel;
import com.engineeringwithspringboot.strava.phone.recording.GpsPoint;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;

/**
 * One system per test class: {@link #configure} chooses the options; the tests press a phone's buttons and feed it
 * GPS fixes with simulated times (an hour's run takes as long as its requests), and look at the result as a friend
 * does, through the gateway.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class SystemTest {

    /** A run's GPS interval, as in the source. */
    protected static final Duration EVERY_5_SECONDS = Duration.ofSeconds(5);

    protected SystemUnderTest system;
    protected Api api;
    protected TestClock clock;

    /** Where the class's clock starts. */
    protected Instant start() {
        return Instant.parse("2026-12-08T07:00:00Z");
    }

    /** The episode's options. */
    protected void configure(SystemUnderTest.Builder system) {
    }

    @BeforeAll
    void startSystem() {
        clock = new TestClock(start());
        LiveChannel inline = Runnable::run;                  // live updates go out in step with the simulated time
        var builder = SystemUnderTest.builder().bean(Service.ACTIVITY, clock).bean(Service.LEADERBOARD, clock)
                .bean(Service.PHONE, inline);
        configure(builder);
        system = builder.start();
        api = new Api(system.uri(Service.GATEWAY));
    }

    @AfterAll
    void stopSystem() {
        if (system != null) {
            system.close();
        }
    }

    protected Phone phone(String athlete) {
        return system.bean(Service.PHONE, Phones.class).of(athlete);
    }

    /** The truth about a route's length: neighbouring points joined up, computed here. */
    protected static int metres(List<GpsPoint> route) {
        double metres = 0;
        for (int i = 1; i < route.size(); i++) {
            metres += route.get(i - 1).metresTo(route.get(i));
        }
        return (int) Math.round(metres);
    }

    /**
     * Waits (a little) until {@code actual} equals {@code expected}. A read that fails meanwhile counts as "not yet";
     * the last value seen is in the message.
     */
    protected static <T> void eventually(String what, Supplier<T> actual, T expected) {
        await().alias(what).atMost(Duration.ofSeconds(8)).pollInterval(Duration.ofMillis(100))
                .ignoreExceptions().untilAsserted(() ->
                        org.assertj.core.api.Assertions.assertThat(actual.get()).as(what).isEqualTo(expected));
    }
}
