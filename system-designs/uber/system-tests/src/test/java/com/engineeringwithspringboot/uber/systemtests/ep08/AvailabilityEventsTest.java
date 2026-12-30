package com.engineeringwithspringboot.uber.systemtests.ep08;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.systemtests.support.Api;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;

/** location-service keeps a copy of who is on a ride. */
class AvailabilityEventsTest extends BusyDriversContract {

    @Override
    String availability() {
        return "events";
    }

    /** The copy is behind: that costs refused offers, never a driver with two rides. */
    @Test
    void aStaleCopyIsOnlySlower() {
        var place = CENTRE.plus(50_000, 0);
        var events = system.bean(Service.LOCATION, KafkaListenerEndpointRegistry.class).getListenerContainer("drivers");
        events.stop();
        everybodyGetsARide(place, "two");
        assertThat(nearby(place)).as("still on the map").hasSize(BUSY);
        long before = refused();
        driver("free-two", place.plus(1_500, 0));
        var ride = api.ride("ben", place);
        eventually("the free one comes", () -> api.get("ben", ride), new Api.Ride(ride, "MATCHED", "free-two"));
        assertThat(refused() - before).as("offers to drivers who are on a ride").isGreaterThanOrEqualTo(10);
        assertThat(offers.count("""
                SELECT count(*) FROM (SELECT driver_id FROM rides WHERE status = 'MATCHED'
                                      GROUP BY driver_id HAVING count(*) > 1) twice""")).isZero();
        events.start();
        eventually("and the copy catches up", () -> nearby(place).size(), 0);
    }

    @Test
    void whoeverIsDoneIsBackOnTheMap() {
        var place = CENTRE.plus(100_000, 0);
        var dee = driver("dee", place);
        var ride = api.ride("cas", place);
        eventually("Dee has a ride", dee::rideId, ride);
        eventually("and is off the map", () -> nearby(place).size(), 0);
        dee.pickUp();
        dee.complete();
        eventually("and back on it, before the next ping", () -> nearby(place), java.util.List.of("dee"));
    }
}
