package com.engineeringwithspringboot.uber.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.systemtests.support.Api;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemTest;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/**
 * The source's first design, end to end: positions in a table, ride-service calling matching-service, a loop in a thread
 * that asks the nearest driver. With one rider, one driver and nothing going wrong, all of it works.
 */
class BaselineTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.CITY, "city.pings", "fixed")
                .set(Service.LOCATION, "location.store", "table")
                .set(Service.LOCATION, "location.expiry", "none")
                .set(Service.LOCATION, "location.availability", "ignore")
                .set(Service.RIDE, "rides.request", "insert")
                .set(Service.RIDE, "rides.assign", "trust-lock")
                .set(Service.RIDE, "rides.handoff", "direct")
                .set(Service.MATCHING, "matching.engine", "thread")
                .set(Service.MATCHING, "matching.offer-lock", "memory")
                .set(Service.MATCHING, "matching.on-empty", "give-up");
    }

    @Test
    void aRiderGetsARide() {
        var dee = driver("dee", CENTRE.plus(300, 400));

        var fare = api.fare("ada", CENTRE);
        var ride = Api.rideOf(api.request("ada", fare));
        eventually("Dee accepts", () -> api.get("ada", ride), new Api.Ride(ride, "MATCHED", "dee"));

        assertThat(dee.offers()).singleElement().satisfies(offer -> {
            assertThat(offer.lat()).as("where to pick Ada up").isEqualTo(CENTRE.lat());
            assertThat(offer.lng()).isEqualTo(CENTRE.lng());
        });
        eventually("the phone knows", dee::rideId, ride);
        assertThat(dee.pickUp()).isEqualTo(204);
        assertThat(dee.complete()).isEqualTo(204);
        assertThat(api.status("ada", ride)).isEqualTo("COMPLETED");
        assertThat(api.call(HttpMethod.GET, "eve", "/v1/rides/" + ride, null).status())
                .as("somebody else's ride").isEqualTo(404);
    }
}
