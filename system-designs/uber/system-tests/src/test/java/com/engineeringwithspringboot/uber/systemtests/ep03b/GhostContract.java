package com.engineeringwithspringboot.uber.systemtests.ep03b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemTest;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** A driver has gone home and switched the phone off. Asking them costs the rider ten seconds. */
abstract class GhostContract extends SystemTest {

    abstract String expiry();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.LOCATION, "location.expiry", expiry());
    }

    @Test
    void aPhoneThatIsOffIsNotAsked() {
        var gone = driver("gone", CENTRE.plus(100, 0));
        var working = driver("working", CENTRE.plus(1_000, 0));
        gone.online(false);
        working.ping(clock.advance(Duration.ofSeconds(31)));

        var ride = api.ride("ada", CENTRE);
        eventually("somebody comes", () -> api.status("ada", ride), "MATCHED");
        assertThat(offers.of(ride)).extracting("driverId").as("who was asked").containsExactly("working");
    }
}
