package com.engineeringwithspringboot.showcase.uber.ride.rides;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.ride.support.Api;
import com.engineeringwithspringboot.showcase.uber.ride.support.Contract;
import com.engineeringwithspringboot.showcase.uber.ride.support.Races;
import com.engineeringwithspringboot.showcase.uber.ride.support.RideTest;
import com.engineeringwithspringboot.showcase.uber.ride.support.Together;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

/** One ride, however often it is asked for. */
class RequestsTest extends RideTest {

    private long rides(String rider) {
        return count("SELECT count(*) FROM rides WHERE rider_id = ?", rider);
    }

    @Test
    void askedAgainItIsStillOneRide() {
        var ada = rider();
        var fare = fare(ada);
        var first = request(ada, fare);
        Contract.fits("post", "/api/rides", first);
        assertThat(first.status()).isEqualTo(201);
        assertThat(first.text("status")).isEqualTo("MATCHING");
        assertThat(first.fact("handed-over")).isEqualTo("Ride and search saved in one transaction");
        var again = request(ada, fare);
        Contract.fits("post", "/api/rides", again);
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.text("rideId")).isEqualTo(first.text("rideId"));
        assertThat(again.fact("same-fare")).isEqualTo("Same fare again: this ride already existed");
        assertThat(rides(ada)).isEqualTo(1);
    }

    @RepeatedTest(5)
    void tenAtOnceAreOneRide() {
        var ben = rider();
        var fare = fare(ben);
        var answers = Together.run(10, i -> request(ben, fare));
        assertThat(answers.stream().map(Api.Reply::status)).containsExactlyInAnyOrder(201, 200, 200, 200, 200, 200, 200, 200, 200, 200);
        assertThat(answers.stream().map(answer -> answer.text("rideId")).distinct()).hasSize(1);
        assertThat(rides(ben)).isEqualTo(1);
    }

    /** Gap 3: two tabs, two prices. */
    @RepeatedTest(5)
    void twoFaresAtOnceAreOneRide() {
        var ada = rider();
        var fares = List.of(fare(ada), fare(ada), fare(ada), fare(ada));
        var answers = Together.run(4, i -> request(ada, fares.get(i)));
        assertThat(rides(ada)).isEqualTo(1);
        var ride = answers.stream().filter(answer -> answer.status() == 201).toList();
        assertThat(ride).hasSize(1);
        answers.stream().filter(answer -> answer.status() != 201).forEach(answer -> {
            isProblem(answer, 409, "ride-active");
            assertThat(answer.text("rideId")).isEqualTo(ride.getFirst().text("rideId"));
            Contract.fits("post", "/api/rides", answer);
        });
    }

    /** The new request waits for a cancellation that isn't finished yet, and then nothing is in its way any more. */
    @Test
    void aRequestThatMeetsTheEndOfTheRideBefore() {
        var ada = rider();
        var before = ride(ada);
        var fare = fare(ada);
        var answers = Races.inLine("rides", "UPDATE rides SET status = 'CANCELLED' WHERE id = '" + before + "'", () -> request(ada, fare));
        assertThat(answers.getFirst().status()).isEqualTo(201);
        assertThat(rides(ada)).isEqualTo(2);
    }

    @Test
    void theRideThatIsUnderWayIsFoundAgain() {
        var ada = rider();
        var none = api.get(ada, "/api/rides/current").ok();
        Contract.fits("get", "/api/rides/current", none);
        assertThat(none.body().required("ride").isNull()).isTrue();
        var ride = ride(ada);
        var current = api.get(ada, "/api/rides/current").ok();
        Contract.fits("get", "/api/rides/current", current);
        assertThat(current.body().at("/ride/rideId").asString()).isEqualTo(ride.toString());
        cancel(ada, ride, "MATCHING").ok();
        assertThat(api.get(ada, "/api/rides/current").body().required("ride").isNull()).isTrue();
    }

    @Test
    void whatIsNoFare() {
        var ada = rider();
        isProblem(request(ada, UUID.randomUUID()), 404, "not-found");
        isInvalid(api.post(ada, "/api/rides", "{}"), "fareId");
        isInvalid(api.post(ada, "/api/rides", "{\"fareId\": \"x\"}"), "fareId");
        isInvalid(api.post(ada, "/api/rides", "{\"fareId\": \"" + fare(ada) + "\", \"cents\": 1}"), "cents");
    }
}
