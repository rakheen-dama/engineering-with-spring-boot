package com.engineeringwithspringboot.uber.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.uber.city.phone.Phone.Behaviour;
import com.engineeringwithspringboot.uber.systemtests.support.Api;
import com.engineeringwithspringboot.uber.systemtests.support.Infra;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemTest;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.uber.city.Place;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.http.HttpMethod;

/** The system as it runs by default: every episode's fix together, a ride through all of it, and its borders. */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class WholeSystemTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.MATCHING, "matching.assignment", "batched")            // the shipped default
                .set(Service.MATCHING, "matching.batch-window", "200ms");
    }

    @Test
    @Order(1)
    void aRideFromTheEstimateToTheEnd() {
        driver("far", CENTRE.plus(2_000, 0));
        var near = driver("near", CENTRE.plus(200, 0));
        var ride = api.ride("ada", CENTRE);
        eventually("the nearest driver accepts", () -> api.get("ada", ride), new Api.Ride(ride, "MATCHED", "near"));
        eventually("the phone knows", near::rideId, ride);
        near.pickUp();
        assertThat(near.complete()).isEqualTo(204);
        assertThat(near.complete()).as("said twice").isEqualTo(204);
        assertThat(api.status("ada", ride)).isEqualTo("COMPLETED");

        var next = api.ride("ben", CENTRE);
        eventually("and is free for the next one", () -> api.get("ben", next), new Api.Ride(next, "MATCHED", "near"));
    }

    @Test
    @Order(2)
    void noServiceReadsAnothersDatabase() {
        assertThatThrownBy(() -> DriverManager.getConnection(Infra.jdbcUrl(system.ridesDatabase()), "location",
                "location")).hasMessageContaining("permission denied");
        assertThatThrownBy(() -> DriverManager.getConnection(Infra.jdbcUrl(system.locationsDatabase()), "ride",
                "ride")).hasMessageContaining("permission denied");
    }

    @Test
    @Order(3)
    void noServiceTouchesAnothersKeys() {
        var client = RedisClient.create(RedisURI.builder(RedisURI.create(Infra.redis(0)))
                .withAuthentication("matching", "matching".toCharArray()).build());
        try (var connection = client.connect()) {
            assertThatThrownBy(() -> connection.sync().set("geo:driver:near", "x")).hasMessageContaining("NOPERM");
            assertThatThrownBy(() -> connection.sync().flushall()).hasMessageContaining("NOPERM");
        } finally {
            client.shutdown();
        }
    }

    @Test
    @Order(4)
    void theGatewayKeepsInternalsInside() {
        assertThat(api.call(HttpMethod.GET, "ada", "/internal/drivers/nearby?lat=0&lng=0&radiusMetres=9&limit=9", null)
                .status()).isEqualTo(404);
        assertThat(api.call(HttpMethod.PUT, "ada", "/internal/rides/" + UUID.randomUUID() + "/offers/" + UUID.randomUUID(),
                Map.of()).status()).isEqualTo(404);
        assertThat(api.call(HttpMethod.POST, "ada", "/internal/matches", Map.of()).status()).isEqualTo(404);
        assertThat(api.call(HttpMethod.POST, "ada", "/v1/fares", "x".repeat(10_000)).status()).isEqualTo(413);
        assertThat(sentInChunks("/v1/fares")).as("too long, without saying so").isEqualTo(413);
    }

    private int sentInChunks(String path) {
        var request = HttpRequest.newBuilder(URI.create(system.uri(Service.GATEWAY) + path)).header("X-User-Id", "ada")
                .header("Content-Type", "application/json").timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(new byte[100_000]))).build();
        try (var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** To the other side of the world: 26 million metres by road, and 90 times that is no int. */
    @Test
    @Order(4)
    void theLongestTripHasAPrice() {
        var fare = api.call(HttpMethod.POST, "ada", "/v1/fares", Map.of("pickup", CENTRE,
                "destination", new Place(-CENTRE.lat(), CENTRE.lng() - 180)));
        assertThat(fare.json().get("cents").asInt()).isGreaterThan(2_000_000);
    }

    @Test
    @Order(5)
    void nobodyActsForSomebodyElse() {
        assertThat(api.request("eve", api.fare("ada", CENTRE)).status()).as("another rider's estimate").isEqualTo(404);
        var place = CENTRE.plus(30_000, 0);
        var dee = driver("dee", place).behaves(Behaviour.BY_HAND);
        var ride = api.ride("ada", place);
        eventually("Dee is asked", () -> dee.offers().size(), 1);
        var answer = Map.of("offerId", dee.offers().getFirst().offerId(), "answer", "ACCEPT");
        assertThat(api.call(HttpMethod.PATCH, "eve", "/v1/rides/" + ride, answer).status()).isEqualTo(404);
        assertThat(api.call(HttpMethod.POST, "eve", "/v1/rides/" + ride + "/cancel", null).status()).isEqualTo(404);
        assertThat(dee.answer(dee.offers().getFirst(), true)).isEqualTo(200);
        assertThat(api.call(HttpMethod.PATCH, "dee", "/v1/rides/" + ride, answer).status())
                .as("the same yes again: its answer got lost").isEqualTo(200);
    }

    /** A yes needs ride-service only. */
    @Test
    @Order(6)
    void aDriverCanAcceptWhileMatchingIsDown() {
        var place = CENTRE.plus(60_000, 0);
        var dee = driver("dee-2", place).behaves(Behaviour.BY_HAND);
        var ride = api.ride("ada", place);
        eventually("Dee is asked", () -> dee.offers().size(), 1);
        system.stop(Service.MATCHING);
        assertThat(dee.answer(dee.offers().getFirst(), true)).isEqualTo(200);
        assertThat(api.get("ada", ride)).isEqualTo(new Api.Ride(ride, "MATCHED", "dee-2"));
        system.start(Service.MATCHING);
    }

    @Test
    @Order(7)
    void theGatewaySaysWhoIsDown() {
        system.stop(Service.LOCATION);
        assertThat(api.call(HttpMethod.POST, "dee", "/v1/drivers/location",
                Map.of("session", "s", "seq", 1, "lat", 1, "lng", 1)).status()).isEqualTo(502);
        assertThat(api.fare("ada", CENTRE)).as("an estimate doesn't need it").isNotNull();
        assertThat(api.status("ada", offers.all().getLast().rideId())).as("nor does a look at a ride").isEqualTo("MATCHED");
    }
}
