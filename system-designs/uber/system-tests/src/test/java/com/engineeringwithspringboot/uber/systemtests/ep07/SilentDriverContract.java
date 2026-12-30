package com.engineeringwithspringboot.uber.systemtests.ep07;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.city.phone.Phone.Behaviour;
import com.engineeringwithspringboot.uber.systemtests.support.Offers.Offer;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemTest;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Four drivers, nearest first: one has left the phone on the passenger seat, one says no after a second, one says yes after a
 * second and a half, the last is never needed. While the first one is being asked, matching-service is restarted.
 * Offers are open for 2 s.
 */
abstract class SilentDriverContract extends SystemTest {

    abstract String engine();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.MATCHING, "matching.engine", engine());
    }

    @Test
    void oneAfterTheOther() {
        var silent = driver("1-silent", CENTRE.plus(100, 0)).behaves(Behaviour.SILENT);
        driver("2-says-no", CENTRE.plus(200, 0)).behaves(Behaviour.DECLINE).thinksFor(Duration.ofSeconds(1));
        driver("3-says-yes", CENTRE.plus(300, 0)).thinksFor(Duration.ofMillis(1_500));
        driver("4-not-needed", CENTRE.plus(400, 0)).behaves(Behaviour.SILENT);

        var ride = api.ride("ada", CENTRE);
        eventually("the first one is asked", () -> silent.offers().size(), 1);
        system.stop(Service.MATCHING);
        system.start(Service.MATCHING);

        eventually("a driver is found", Duration.ofSeconds(20), () -> api.status("ada", ride), "MATCHED");
        assertThat(offers.of(ride)).extracting(Offer::driverId).as("who was asked, in this order")
                .containsExactly("1-silent", "2-says-no", "3-says-yes");
        assertThat(offers.overlapping(Offer::rideId)).as("offers for the same ride open at the same time").isEmpty();
        assertThat(api.get("ada", ride).driverId()).isEqualTo("3-says-yes");
    }
}
