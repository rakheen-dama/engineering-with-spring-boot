package com.engineeringwithspringboot.showcase.uber.city.map;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.city.support.Api;
import com.engineeringwithspringboot.showcase.uber.city.support.CityTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The maps provider, as ride-service asks it. */
class MapsTest extends CityTest {

    @AfterEach
    void answering() {
        assertThat(maps(true).status()).isEqualTo(200);
    }

    @Test
    void theVectors() throws IOException {
        var vectors = Api.JSON.readTree(Files.readString(Path.of("../contracts/vectors/prices.json")));
        assertThat(vectors.get("cases")).isNotEmpty();
        for (var v : vectors.get("cases")) {
            var route = route(vectors.get("pickup"), v.get("destination"));
            assertThat(route.status()).isEqualTo(200);
            assertThat(route.body().get("metres").asInt()).isEqualTo(v.get("metres").asInt());
            assertThat(route.body().get("seconds").asInt()).isEqualTo(v.get("seconds").asInt());
        }
    }

    @Test
    void switchedOffTheyRefuseEverythingUntilTheyAreBack() throws IOException {
        var place = Api.JSON.readTree("{\"lat\": -26.2, \"lng\": 28.04}");
        var city = maps(false);
        assertThat(city.body().get("partners").toString()).isEqualTo("{\"maps\":false,\"push\":true}");
        isProblem(route(place, place), 503, "maps-refused");
        assertThat(maps(true).body().at("/partners/maps").asBoolean()).isTrue();
        assertThat(route(place, place).status()).isEqualTo(200);
    }

    @Test
    void placesThatAreNone() {
        for (var query : new String[] {"fromLat=NaN&fromLng=1&toLat=1&toLng=1", "fromLat=1&fromLng=181&toLat=1&toLng=1",
                "fromLat=1&fromLng=1&toLat=Infinity&toLng=1", "fromLat=1&fromLng=1&toLat=1&toLng=x", "fromLat=1&fromLng=1&toLat=1"}) {
            isProblem(api.send("GET", RIDE, null, "/maps/route?" + query, null), 400, "invalid-request");
        }
    }

    private Api.Reply maps(boolean answering) {
        return api.send("PUT", GATEWAY, "gwen", "/api/city/partners/maps", "{\"answering\": " + answering + "}");
    }

    private Api.Reply route(JsonNode from, JsonNode to) {
        return api.send("GET", RIDE, null, "/maps/route?fromLat=%s&fromLng=%s&toLat=%s&toLng=%s".formatted(from.get("lat"), from.get("lng"),
                to.get("lat"), to.get("lng")), null);
    }
}
