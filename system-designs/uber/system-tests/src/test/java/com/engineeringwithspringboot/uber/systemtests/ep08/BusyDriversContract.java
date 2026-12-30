package com.engineeringwithspringboot.uber.systemtests.ep08;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.city.Place;
import com.engineeringwithspringboot.uber.systemtests.support.Api;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemTest;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** Arrivals: twelve drivers are loading suitcases, one is free a little further off. */
abstract class BusyDriversContract extends SystemTest {

    static final int BUSY = 12;

    abstract String availability();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.LOCATION, "location.availability", availability());
    }

    @Test
    void theFreeDriverIsFoundAtOnce() {
        everybodyGetsARide(CENTRE, "one");
        copyCatchesUp();
        long before = refused();
        driver("free-one", CENTRE.plus(1_500, 0));
        var ride = api.ride("ada", CENTRE);
        eventually("the free one comes", () -> api.get("ada", ride), new Api.Ride(ride, "MATCHED", "free-one"));
        long refused = refused() - before;
        System.out.println(availability() + ": " + refused + " offers refused before the free driver was asked");
        assertThat(refused).as("offers to drivers who are on a ride").isLessThanOrEqualTo(2);
    }

    void everybodyGetsARide(Place place, String group) {
        IntStream.range(0, BUSY).forEach(i -> driver("busy-" + group + "-" + i, place.plus(20 * i, 0)));
        var rides = IntStream.range(0, BUSY).mapToObj(i -> api.ride(group + "-" + i, place)).toList();
        for (int i = 0; i < BUSY; i++) {
            int rider = i;
            eventually("rider " + i + " has a driver", () -> api.status(group + "-" + rider, rides.get(rider)), "MATCHED");
        }
    }

    /** The events need a moment. An option that doesn't read them gets the same moment. */
    private void copyCatchesUp() {
        for (int i = 0; i < 60 && !nearby(CENTRE).isEmpty(); i++) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    List<String> nearby(Place place) {
        var found = new Api(system.uri(Service.LOCATION)).call(HttpMethod.GET, "tests", "/internal/drivers/nearby?lat="
                + place.lat() + "&lng=" + place.lng() + "&radiusMetres=3000&limit=50", null).json().get("drivers");
        return found.findValuesAsString("driverId");
    }

    long refused() {
        return new Api(system.uri(Service.RIDE)).call(HttpMethod.GET, "tests", "/internal/stats", null).json()
                .get("offersRefused").asLong();
    }
}
