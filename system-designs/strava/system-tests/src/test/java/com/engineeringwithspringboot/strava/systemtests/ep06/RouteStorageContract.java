package com.engineeringwithspringboot.strava.systemtests.ep06;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.systemtests.support.RouteBytes;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Test;

/**
 * Episode 6: what a route costs to keep. The source estimates 24 bytes a point (two coordinates and a time, 8 each),
 * 547 TB a year. Postgres's own count of the bytes must not be more than that: row headers and indexes included.
 */
abstract class RouteStorageContract extends SystemTest {

    private static final int RUNS = 40;
    private static final int POINTS = 600;

    /** activity.routes */
    abstract String routes();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.ACTIVITY, "activity.routes", routes());
    }

    @Test
    void aPointTakesNoMoreThanItsThreeNumbers() throws Exception {
        api.athlete("ada", "ZA");
        for (int i = 0; i < RUNS; i++) {
            var run = Course.run(i).points(POINTS, EVERY_5_SECONDS, start().plusSeconds(3600L * i));
            var id = api.save("ada", "RUN", run, run.getLast().at());
            if (i == 0) {
                assertThat(api.detail("ada", "ada", id).route()).as("the route as recorded").isEqualTo(run);
            }
        }
        double perPoint = (double) RouteBytes.stored(system) / (RUNS * POINTS);
        System.out.printf("%s: %.1f bytes per point%n", routes(), perPoint);
        assertThat(perPoint).as("bytes stored per point").isLessThanOrEqualTo(24);
    }
}
