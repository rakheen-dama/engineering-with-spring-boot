package com.engineeringwithspringboot.uber.systemtests.ep02;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.systemtests.support.Api;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemTest;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** "Request" was pressed, and no answer came. Pressing it again must not send a second car. */
abstract class DoubleTapContract extends SystemTest {

    abstract String request();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.RIDE, "rides.request", request());
    }

    @Test
    void askedAgainItIsStillOneRide() {
        IntStream.range(0, 3).forEach(i -> driver("driver-" + i, CENTRE.plus(100 * i, 0)));
        var fare = api.fare("ada", CENTRE);
        var first = Api.rideOf(api.request("ada", fare));          // imagine this answer lost
        var again = Api.rideOf(api.request("ada", fare));
        eventually("a driver is on the way", () -> api.status("ada", again), "MATCHED");
        eventually("and the first request is settled too", () -> api.status("ada", first), "MATCHED");
        assertThat(offers.count("SELECT count(*) FROM drivers WHERE ride_id IS NOT NULL")).as("drivers on their way to Ada")
                .isEqualTo(1);
        assertThat(again).isEqualTo(first);
    }

    @Test
    void tenAtOnceAreStillOneRide() throws Exception {
        var fare = api.fare("ben", CENTRE.plus(50_000, 0));
        var go = new CountDownLatch(1);
        var rides = new HashSet<UUID>();
        try (var taps = Executors.newVirtualThreadPerTaskExecutor()) {
            var answers = IntStream.range(0, 10).mapToObj(i -> taps.submit(() -> {
                go.await();
                return Api.rideOf(api.request("ben", fare));
            })).toList();
            go.countDown();
            for (var answer : answers) {
                rides.add(answer.get(20, TimeUnit.SECONDS));
            }
        }
        assertThat(rides).as("rides Ben has now").hasSize(1);
    }
}
