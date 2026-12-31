package com.engineeringwithspringboot.showcase.uber.city.concert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.city.map.Place;
import com.engineeringwithspringboot.showcase.uber.city.support.Api;
import com.engineeringwithspringboot.showcase.uber.city.support.App;
import com.engineeringwithspringboot.showcase.uber.city.support.FakeKerbline;
import com.engineeringwithspringboot.showcase.uber.city.support.FakeKerbline.Reply;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ConcertTest {

    private final FakeKerbline kerbline = new FakeKerbline();
    private App app;

    @BeforeEach
    void open() {
        app = new App(kerbline.url()).ready();
        kerbline.requests.clear();
    }

    @AfterEach
    void close() {
        app.close();
        kerbline.close();
    }

    @Test
    void everybodyHasAPriceBeforeAnybodyRequestsAndThenAllDo() {
        assertThat(app.city().get("concert").isNull()).isTrue();
        var answer = concert(40);
        assertThat(answer.status()).isEqualTo(202);
        assertThat(answer.body().at("/concert/riders").asInt()).isEqualTo(40);
        assertThat(answer.body().at("/concert/startedAt").isNull()).isTrue();

        await().atMost(Duration.ofSeconds(10)).until(() -> standing().get("requested").asInt() == 40);
        long lastPrice = kerbline.requests("fan-.*", "POST", "/api/fares").getLast().at();
        assertThat(kerbline.requests("fan-.*", "POST", "/api/rides")).hasSize(40).allSatisfy(ride -> assertThat(ride.at()).isGreaterThanOrEqualTo(lastPrice));
        assertThat(standing().get("startedAt").asString()).matches("2.*Z");
        var stadium = new Place(-26.2041, 28.0473);
        assertThat(kerbline.requests("fan-.*", "POST", "/api/fares")).allSatisfy(fare -> {
            assertThat(fare.body().get("pickup").get("lat").asDouble()).isEqualTo(stadium.lat());
            var to = fare.body().get("destination");
            assertThat(stadium.metresTo(new Place(to.get("lat").asDouble(), to.get("lng").asDouble()))).isBetween(2_990.0, 8_010.0);
        });

        assertThat(concert(1).code()).as("not settled yet").isEqualTo("concert-running");
        var rides = kerbline.rides.values().stream().filter(ride -> ride.rider != null).distinct().toList();
        assertThat(rides).hasSize(40);
        rides.subList(0, 30).forEach(ride -> ride.status = "MATCHED");
        rides.subList(30, 40).forEach(ride -> ride.status = "NO_DRIVERS");
        await().atMost(Duration.ofSeconds(5)).until(() -> !standing().get("settledAt").isNull());
        assertThat(standing().get("matched").asInt()).isEqualTo(30);
        assertThat(standing().get("nobody").asInt()).isEqualTo(10);
        assertThat(standing().get("failed").asInt()).isZero();
        assertThat(kerbline.requests("fan-.*", "PUT", "/api/me").getFirst().body().has("car")).as("riders").isFalse();

        assertThat(concert(5).status()).isEqualTo(202);
        await().atMost(Duration.ofSeconds(10)).until(() -> standing().get("requested").asInt() == 5);
        assertThat(kerbline.requests("fan-.*", "POST", "/api/rides").subList(40, 45)).as("whoever is on a ride stays away")
                .extracting(FakeKerbline.Request::who).doesNotContainAnyElementsOf(rides.subList(0, 30).stream().map(ride -> ride.rider).toList());
    }

    /** They count too, or it would never be settled. */
    @Test
    void whoGetsNoPriceOrNoRideHasFailed() {
        kerbline.instead = request -> request.is("POST", "/api/fares") && request.who().equals("fan-0") ? Reply.problem(503, "price-unavailable")
                : request.is("POST", "/api/rides") && request.who().equals("fan-1") ? Reply.problem(409, "fare-expired")
                : request.is("GET", "/api/rides/[0-9a-f-]*") ? Reply.problem(404, "not-found") : null;
        concert(3);
        await().atMost(Duration.ofSeconds(12)).until(() -> !standing().get("settledAt").isNull());
        assertThat(standing().get("failed").asInt()).isEqualTo(3);
        assertThat(standing().get("requested").asInt()).isEqualTo(1);
        assertThat(kerbline.requests("fan-0", "POST", "/api/fares")).as("every try").hasSize(4);
        assertThat(kerbline.requests("fan-1", "POST", "/api/rides")).as("a no is final").hasSize(1);
    }

    private JsonNode standing() {
        return app.city().get("concert");
    }

    private Api.Reply concert(int riders) {
        return app.api.post("gwen", "/api/city/concert", "{\"riders\": " + riders + ", \"at\": {\"lat\": -26.2041, \"lng\": 28.0473}}");
    }
}
