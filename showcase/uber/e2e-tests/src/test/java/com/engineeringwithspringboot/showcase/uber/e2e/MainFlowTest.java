package com.engineeringwithspringboot.showcase.uber.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;

/**
 * The main flow once, through every part and every topic: a price, a request, a push, a yes, a car that comes nearer, a trip that both
 * see; a no, and the next driver; a search that is stopped; and a small concert with the city's own drivers. What goes wrong on the way is each service's tests' and the
 * journeys' business (qa/).
 */
class MainFlowTest {

    /** Four of the journeys' areas, 40 km apart (contracts/vectors/regions.json). */
    private static final double LAT = -26.2041;
    private static final double J1 = 28.448121;
    private static final double J2 = 28.848942;
    private static final double J3 = 29.249762;
    private static final double J8 = 31.253867;

    private static final double METRES_EAST = 1 / 99_790.0;          // degrees of longitude, at this latitude

    @Test
    void fromAPriceToATripAndAConcert() throws Exception {
        try (var kerbline = new Kerbline().start()) {
            var ada = new Caller(kerbline.url(), "ada");
            var gwen = new Caller(kerbline.url(), "gwen");
            await().atMost(Duration.ofMinutes(1)).until(() -> ada.get("/api/system/health").required("status").asString().equals("UP"));
            theServicesOfferWhatTheContractSays(ada);
            await().atMost(Duration.ofMinutes(1)).until(() -> gwen.get("/api/city").required("ready").asBoolean());

            aRide(kerbline, ada, gwen);
            aNoAndTheNextDriver(kerbline, gwen);
            aSearchThatIsStopped(new Caller(kerbline.url(), "cas"));
            aConcert(gwen);
        }
    }

    /** Every public operation is in its owner's docs, and nothing else is. */
    private static void theServicesOfferWhatTheContractSays(Caller anybody) throws IOException {
        Map<String, Map<String, Map<String, ?>>> contract = new Yaml().load(Files.readString(Path.of("../contracts/openapi/public-api.yaml")));
        for (var service : List.of("ride-service", "location-service", "city")) {
            var promised = new TreeSet<String>();
            contract.get("paths").forEach((path, methods) -> methods.forEach((method, item) -> {
                if (item instanceof Map<?, ?> operation && service.equals(operation.get("x-service"))) {
                    promised.add(method + " " + path);
                }
            }));
            var offered = new TreeSet<String>();
            anybody.get("/api/docs/" + service).required("paths").properties().forEach(path ->
                    path.getValue().propertyNames().forEach(method -> offered.add(method + " " + path.getKey())));
            assertThat(offered).as(service).isEqualTo(promised);
        }
    }

    private static void aRide(Kerbline kerbline, Caller ada, Caller dispatcher) throws Exception {
        var dee = new Caller(kerbline.url(), "dee");
        var ben = new Caller(kerbline.url(), "ben");
        try (var phone = new DriversPhone(dee, LAT, J1 + 400 * METRES_EAST)) {
            await("she is free").atMost(Duration.ofSeconds(10)).until(() -> freeDrivers(dispatcher).contains("dee"));
            var fare = price(ada, J1);
            assertThat(fare.required("cents").asInt()).isPositive();
            var fareId = Map.of("fareId", fare.required("fareId").asString());
            var ride = ada.ask(201, "POST", "/api/rides", fareId);
            var address = "/api/rides/" + ride.required("rideId").asString();
            assertThat(ride.required("status").asString()).isEqualTo("MATCHING");
            assertThat(ada.ask(200, "POST", "/api/rides", fareId).required("rideId")).as("the same fare is the same ride").isEqualTo(ride.required("rideId"));

            var offerId = phone.awaitOffer(20);
            var offer = dee.get("/api/driver").required("offer");
            assertThat(offer.required("offerId").asString()).isEqualTo(offerId);
            assertThat(offer.required("riderName").asString()).isEqualTo("Ada");
            assertThat(offer.required("cents")).isEqualTo(fare.required("cents"));
            dee.ask(404, "GET", address, null);
            var yes = Map.of("answer", "ACCEPT");
            assertThat(dee.ask(200, "PUT", "/api/driver/offers/" + offerId, yes).at("/ride/rideId")).isEqualTo(ride.required("rideId"));

            var matched = ada.get(address);
            assertThat(matched.required("status").asString()).isEqualTo("MATCHED");
            assertThat(matched.at("/driver/name").asString()).isEqualTo("Dee");
            assertThat(matched.at("/driver/plate").asString()).isEqualTo("KRB 104");
            assertThat(matched.required("asked").asInt()).isEqualTo(1);
            assertThat(ada.get("/api/rides/current").at("/ride/rideId")).isEqualTo(ride.required("rideId"));
            phone.moveTo(LAT, J1 + 100 * METRES_EAST);
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(ada.get(address + "/car").at("/position/lng").asDouble())
                    .as("the car has come nearer").isBetween(J1 + 99 * METRES_EAST, J1 + 101 * METRES_EAST));

            await("uber.drivers: on a ride, so not free, though her phone goes on").atMost(Duration.ofSeconds(10))
                    .until(() -> !freeDrivers(dispatcher).contains("dee"));
            phone.moveTo(LAT, J1);
            assertThat(freeDrivers(dispatcher)).as("nor after another ping").doesNotContain("dee");

            for (var stranger : List.of("", "/car")) {
                ben.ask(404, "GET", address + stranger, null);
            }
            ben.ask(404, "POST", address + "/complete", null);
            dee.ask(200, "POST", address + "/pickup", null);
            assertThat(ada.ask(409, "POST", address + "/cancel", Map.of("while", "MATCHED")).required("rideStatus").asString()).isEqualTo("PICKED_UP");
            dee.ask(200, "POST", address + "/complete", null);

            for (var person : List.of(ada, dee)) {
                var trip = person.get("/api/rides").at("/items/0");
                assertThat(trip.required("rideId")).isEqualTo(ride.required("rideId"));
                assertThat(trip.required("status").asString()).isEqualTo("COMPLETED");
                assertThat(trip.required("cents")).isEqualTo(fare.required("cents"));
            }
            assertThat(dee.get("/api/driver").required("ride").isNull()).as("free again").isTrue();
            var search = dispatcher.get("/api/dispatch/rides").at("/items/0");
            assertThat(search.at("/ride/rideId")).isEqualTo(ride.required("rideId"));
            assertThat(search.at("/offers/0/outcome").asString()).isEqualTo("ACCEPTED");
            await().atMost(Duration.ofSeconds(10)).until(() -> freeDrivers(dispatcher).contains("dee"));
            phone.goOffDuty();
            assertThat(freeDrivers(dispatcher)).doesNotContain("dee");
        }
    }

    /** A no is heard at once ({@code uber.ride-updates}); without it, the search would wait until the offer has run out, 10 s. */
    private static void aNoAndTheNextDriver(Kerbline kerbline, Caller dispatcher) throws Exception {
        var ben = new Caller(kerbline.url(), "ben");
        var eli = new Caller(kerbline.url(), "eli");
        var finn = new Caller(kerbline.url(), "finn");
        try (var near = new DriversPhone(eli, LAT, J3 + 100 * METRES_EAST); var further = new DriversPhone(finn, LAT, J3 + 500 * METRES_EAST)) {
            var address = "/api/rides/" + ben.ask(201, "POST", "/api/rides", Map.of("fareId", price(ben, J3).required("fareId").asString()))
                    .required("rideId").asString();
            eli.ask(200, "PUT", "/api/driver/offers/" + near.awaitOffer(20), Map.of("answer", "DECLINE"));
            finn.ask(200, "PUT", "/api/driver/offers/" + further.awaitOffer(20), Map.of("answer", "ACCEPT"));

            var offers = dispatcher.get("/api/dispatch/rides").at("/items/0/offers");
            assertThat(offers.valueStream().map(offer -> offer.required("driverId").asString() + " " + offer.required("outcome").asString()))
                    .containsExactly("eli DECLINED", "finn ACCEPTED");
            assertThat(Instant.parse(offers.at("/1/offeredAt").asString())).as("well before the first offer would have run out")
                    .isBefore(Instant.parse(offers.at("/0/expiresAt").asString()).minusSeconds(3));
            finn.ask(200, "POST", address + "/pickup", null);
            finn.ask(200, "POST", address + "/complete", null);
            near.goOffDuty();
            further.goOffDuty();
        }
    }

    private static List<String> freeDrivers(Caller dispatcher) {
        return dispatcher.get("/api/dispatch/drivers?lat=" + LAT + "&lng=" + J1).required("drivers").valueStream()
                .map(driver -> driver.required("driverId").asString()).toList();
    }

    private static void aSearchThatIsStopped(Caller cas) {
        var ride = cas.ask(201, "POST", "/api/rides", Map.of("fareId", price(cas, J2).required("fareId").asString()));
        var address = "/api/rides/" + ride.required("rideId").asString();
        var another = cas.ask(409, "POST", "/api/rides", Map.of("fareId", price(cas, J2).required("fareId").asString()));
        assertThat(another.required("code").asString()).isEqualTo("ride-active");
        assertThat(another.required("rideId")).isEqualTo(ride.required("rideId"));
        assertThat(cas.ask(200, "POST", address + "/cancel", Map.of("while", "MATCHING")).required("status").asString()).isEqualTo("CANCELLED");
        assertThat(cas.get("/api/rides/current").required("ride").isNull()).isTrue();
    }

    /** Eight riders, twelve drivers who all say yes: nobody is left standing. */
    private static void aConcert(Caller dispatcher) {
        var stadium = Map.of("lat", LAT, "lng", J8);
        var city = dispatcher.ask(200, "POST", "/api/city/drivers", Map.of("count", 12, "around", stadium, "radiusMetres", 1_500, "rideSeconds", 4));
        assertThat(city.at("/drivers/onDuty").asInt()).isEqualTo(12);
        dispatcher.ask(202, "POST", "/api/city/concert", Map.of("riders", 8, "at", stadium));
        var over = await().atMost(Duration.ofSeconds(80)).pollInterval(Duration.ofSeconds(1))
                .until(() -> dispatcher.get("/api/city").required("concert"), concert -> !concert.required("settledAt").isNull());
        assertThat(over.required("requested").asInt()).isEqualTo(8);
        assertThat(over.required("matched").asInt()).isEqualTo(8);
        await("the rides end, and the drivers go home").atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofSeconds(1)).until(() ->
                dispatcher.ask(200, "DELETE", "/api/city/drivers", null).required("drivers").toString().equals("{\"onDuty\":0,\"silent\":0,\"onRide\":0}"));
    }

    /** For a trip of 5 km. */
    private static JsonNode price(Caller rider, double lng) {
        return rider.ask(201, "POST", "/api/fares", Map.of("pickup", Map.of("lat", LAT, "lng", lng),
                "destination", Map.of("lat", LAT, "lng", lng + 5_000 * METRES_EAST)));
    }
}
