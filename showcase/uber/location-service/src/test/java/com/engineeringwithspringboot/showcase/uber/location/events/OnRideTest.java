package com.engineeringwithspringboot.showcase.uber.location.events;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.location.support.Ground;
import com.engineeringwithspringboot.showcase.uber.location.support.Kafka;
import com.engineeringwithspringboot.showcase.uber.location.support.LocationTest;
import com.engineeringwithspringboot.showcase.uber.location.support.Together;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The copy of who is on a ride: they are off the map, and back on it without a new ping. */
class OnRideTest extends LocationTest {

    @Test
    void offTheMapAndBackOnIt() {
        var here = somewhere();
        var there = Ground.from(here, 20_000, 0);
        var dee = somebody("dee");
        var session = onDuty(dee, here);
        onRide(dee, true, 1);
        awaitApplied();
        assertThat(near(here)).isEmpty();

        ping(dee, session, 2, there);
        assertThat(near(there)).as("pinging on a ride").isEmpty();
        assertThat(position(dee).body().at("/position/lng").asDouble()).as("the rider sees the car all the same").isEqualTo(there.lng());

        onRide(dee, false, 2);
        awaitApplied();
        assertThat(near(there)).as("free, before the next ping").containsExactly(dee);
        assertThat(near(here)).isEmpty();
    }

    /** At least once, and after a failure perhaps not in order. */
    @Test
    void anOlderVersionChangesNothing() {
        var here = somewhere();
        var dee = somebody("dee");
        onDuty(dee, here);
        onRide(dee, false, 4);
        onRide(dee, true, 3);
        awaitApplied();
        assertThat(near(here)).containsExactly(dee);
        onRide(dee, true, 5);
        onRide(dee, true, 5);
        onRide(dee, false, 4);
        awaitApplied();
        assertThat(near(here)).isEmpty();
    }

    @Test
    void offDutyDuringARideStaysOffDuty() {
        var here = somewhere();
        var dee = somebody("dee");
        var session = onDuty(dee, here);
        onRide(dee, true, 1);
        awaitApplied();
        offDuty(dee, session);
        onRide(dee, false, 2);
        onRide(somebody("never-seen"), false, 0);
        awaitApplied();
        assertThat(near(here)).isEmpty();
    }

    /** A ping under way may put them back on the map for a moment; the next one doesn't. */
    @Test
    void aPingAtTheSameMoment() {
        for (int round = 0; round < 20; round++) {
            var here = somewhere();
            var dee = somebody("dee");
            var session = onDuty(dee, here);
            Together.run(4, i -> {
                if (i == 0) {
                    onRide(dee, true, 1);
                    return null;
                }
                return ping(dee, session, i + 1, here);
            });
            awaitApplied();
            ping(dee, session, 9, here);
            assertThat(near(here)).as("on a ride, round %d", round).isEmpty();

            Together.run(4, i -> {
                if (i == 0) {
                    onRide(dee, false, 2);
                    return null;
                }
                return ping(dee, session, i + 10, here);
            });
            awaitApplied();
            assertThat(near(here)).as("free again, round %d", round).containsExactly(dee);
        }
    }

    @Test
    void whatCannotBeReadIsPassedOver() {
        var here = somewhere();
        var dee = somebody("dee");
        onDuty(dee, here);
        for (var value : List.of("secret nonsense", "null", "[]", "{\"driverId\":\"" + dee + "\",\"busy\":true}",
                "{\"driverId\":\"" + dee + "\",\"busy\":\"yes\",\"version\":3}", "{\"driverId\":\"geo:x\",\"busy\":true,\"version\":3}")) {
            Kafka.shared().send(topic, dee, value);
        }
        Kafka.shared().send(topic, dee, null);
        onRide(dee, true, 1);
        awaitApplied();
        assertThat(near(here)).isEmpty();
    }
}
