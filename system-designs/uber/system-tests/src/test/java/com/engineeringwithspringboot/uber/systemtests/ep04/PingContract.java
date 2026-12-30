package com.engineeringwithspringboot.uber.systemtests.ep04;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.location.LocationStore;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemTest;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import java.time.Duration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * An hour of a driver's shift, second by second: 20 minutes waiting at the station, 15 in town traffic (5 m/s), 9 on
 * the motorway (30 m/s), 16 waiting again. The phone knows where it is every second; what counts is what it sends.
 */
abstract class PingContract extends SystemTest {

    private static final int EVERY_5_SECONDS = 720;

    private double worst;
    private int missing;
    private int searches;
    private int pings;

    abstract String pings();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.CITY, "city.pings", pings());
    }

    @BeforeAll
    void anHour() {
        var phone = driver("dee", CENTRE);
        for (int second = 1; second <= 3_600; second++) {
            double speed = second <= 1_200 ? 0 : second <= 2_100 ? 5 : second <= 2_640 ? 30 : 0;
            phone.drive(phone.place().plus(0, speed), clock.advance(Duration.ofSeconds(1)));
            worst = Math.max(worst, phone.pinged().metresTo(phone.place()));
            if (second % 10 == 0) {
                searches++;
                var at = phone.place();
                missing += system.bean(Service.LOCATION, LocationStore.class).nearby(at.lat(), at.lng(), 1_000, 1)
                        .isEmpty() ? 1 : 0;
            }
        }
        pings = phone.pings();
        System.out.printf("%s: %d pings, at most %.0f m off, missing in %d of %d searches%n", pings(), pings, worst,
                missing, searches);
    }

    @Test
    void farFewerPings() {
        assertThat(pings).as("pings in an hour; every 5 s would be " + EVERY_5_SECONDS).isLessThan(EVERY_5_SECONDS * 6 / 10);
    }

    @Test
    void neverFarOff() {
        assertThat(worst).as("metres between the driver and their last ping").isLessThanOrEqualTo(100);
    }

    @Test
    void alwaysFound() {
        assertThat(missing).as("searches next to the driver that didn't find them, of " + searches).isZero();
    }
}
