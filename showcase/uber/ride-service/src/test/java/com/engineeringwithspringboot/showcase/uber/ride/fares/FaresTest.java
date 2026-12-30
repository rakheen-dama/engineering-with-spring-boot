package com.engineeringwithspringboot.showcase.uber.ride.fares;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.ride.fares.Maps.Route;
import com.engineeringwithspringboot.showcase.uber.ride.support.Contract;
import com.engineeringwithspringboot.showcase.uber.ride.support.Neighbours;
import com.engineeringwithspringboot.showcase.uber.ride.support.Neighbours.Reply;
import com.engineeringwithspringboot.showcase.uber.ride.support.RideTest;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class FaresTest extends RideTest {

    @Autowired
    OldFares old;

    @Test
    void thePricesOfTheVectors() {
        var cases = Contract.vectors("prices").required("cases");
        assertThat(cases).hasSize(5).allSatisfy(one -> assertThat(Fares.cents(new Route(one.required("metres").asInt(), one.required("seconds").asInt())))
                .isEqualTo(one.required("cents").asInt()));
    }

    @Test
    void aPriceForTenMinutes() {
        var ada = rider();
        Neighbours.maps(nth -> Neighbours.ROUTE);
        var fare = api.post(ada, "/api/fares", TRIP);
        Contract.fits("post", "/api/fares", fare);
        assertThat(fare.status()).isEqualTo(201);
        assertThat(fare.body().required("cents").asInt()).isEqualTo(1046);
        assertThat(Duration.between(Instant.parse(fare.text("serverTime")), Instant.parse(fare.text("expiresAt"))))
                .isBetween(Duration.ofMillis(599_000), Duration.ofMinutes(10));
        assertThat(Neighbours.asked()).containsExactly("/maps/route?fromLat=-26.2041&fromLng=28.448121&toLat=-26.177128&toLng=28.488203 " + TO_CITY);
        assertThat(fare(ada)).as("every estimate is a row of its own").isNotEqualTo(fare(ada));
    }

    @Test
    void placesThatAreNone() {
        var ada = rider();
        isInvalid(api.post(ada, "/api/fares", "{}"), "pickup");
        isInvalid(api.post(ada, "/api/fares", TRIP.replace("-26.2041", "-85.06")), "pickup.lat");
        isInvalid(api.post(ada, "/api/fares", TRIP.replace("28.488203", "180.1")), "destination.lng");
        isInvalid(api.post(ada, "/api/fares", TRIP.replace("28.488203", "\"28\"")), "destination.lng");
        isInvalid(api.post(ada, "/api/fares", TRIP.replace("\"lng\": 28.488203", "\"cents\": 1")), "destination.cents");
    }

    /** The maps are asked a second time only if there is time for it: 503 within 4 s, and nothing is written. */
    @Test
    void theMapsFail() {
        var ada = rider();
        Neighbours.maps(nth -> nth == 1 ? Neighbours.REFUSED : Neighbours.ROUTE);
        api.post(ada, "/api/fares", TRIP).ok();
        assertThat(Neighbours.asked()).hasSize(2);

        long before = count("SELECT count(*) FROM fares WHERE rider_id = ?", ada);
        for (var reply : new Reply[] {Neighbours.REFUSED, new Reply(200, "{}"), new Reply(200, "nonsense"), new Reply(200, "{\"metres\": -1, \"seconds\": 1}")}) {
            Neighbours.maps(nth -> reply);
            isProblem(api.post(ada, "/api/fares", TRIP), 503, "price-unavailable");
            assertThat(Neighbours.asked()).as("a second try").hasSize(2);
        }
        Neighbours.maps(nth -> {
            Thread.sleep(4_000);
            return Neighbours.ROUTE;
        });
        long began = System.nanoTime();
        isProblem(api.post(ada, "/api/fares", TRIP), 503, "price-unavailable");
        assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(4));
        assertThat(Neighbours.asked()).as("no second try after a slow one").hasSize(1);
        assertThat(count("SELECT count(*) FROM fares WHERE rider_id = ?", ada)).isEqualTo(before);
    }

    /** Gap 13. More than one round's worth, and what bought a ride stays with the ride. */
    @Test
    void oldPricesThatBoughtNothingAreDeleted() {
        var ada = rider();
        var bought = fare(ada);
        request(ada, bought).ok();
        var fresh = fare(ada);
        var yesterdays = fare(ada);
        db.sql("UPDATE fares SET expires_at = this_moment() - interval '23 hours 59 minutes' WHERE id = ?").param(yesterdays).update();
        db.sql("UPDATE fares SET expires_at = this_moment() - interval '3 days' WHERE id = ?").param(bought).update();
        db.sql("""
                INSERT INTO fares (id, rider_id, pickup_lat, pickup_lng, dest_lat, dest_lng, metres, seconds, cents, expires_at)
                SELECT gen_random_uuid(), ?, 1, 1, 1, 1, 1, 1, 200, this_moment() - interval '1 day' FROM generate_series(1, 2500)""").param(ada).update();
        old.sweep();
        assertThat(db.sql("SELECT id FROM fares WHERE rider_id = ?").param(ada).query(java.util.UUID.class).list())
                .containsExactlyInAnyOrder(bought, fresh, yesterdays);
    }
}
