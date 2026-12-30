package com.engineeringwithspringboot.showcase.uber.location.regions;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.location.support.Contract;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** contracts/vectors/regions.json: which cell a place is in, on which server that is, and what a circle touches. */
class RegionsTest {

    private static final Regions REGIONS = new Regions();

    static Stream<JsonNode> places() {
        return Contract.vectors("regions").required("places").valueStream();
    }

    @ParameterizedTest
    @MethodSource("places")
    void aPlace(JsonNode place) {
        var at = new Place(place.required("lat").asDouble(), place.required("lng").asDouble());
        assertThat(REGIONS.of(at)).isEqualTo(place.required("region").asString());
        assertThat(Shards.of(REGIONS.of(at), 3)).isEqualTo(place.required("shard").asInt());
        for (int kilometres : List.of(3, 10)) {
            var asked = place.required("asked" + kilometres + "km").valueStream().toList();
            var touching = REGIONS.touching(at, kilometres * 1_000);
            assertThat(touching.getFirst()).isEqualTo(place.required("region").asString());
            assertThat(touching).containsExactlyInAnyOrderElementsOf(asked.stream().map(a -> a.required("region").asString()).toList());
            asked.forEach(a -> assertThat(Shards.of(a.required("region").asString(), 3)).isEqualTo(a.required("shard").asInt()));
        }
    }

    @Test
    void driversHaveAShardToo() {
        assertThat(Contract.vectors("regions").required("drivers")).isNotEmpty().allSatisfy(driver ->
                assertThat(Shards.of(driver.required("driverId").asString(), 3)).isEqualTo(driver.required("shard").asInt()));
    }

    @Test
    void aBorderGoesRoundItsRegion() {
        var border = REGIONS.border("85bcc223fffffff");
        assertThat(border).hasSizeBetween(5, 10);
        double lat = border.stream().mapToDouble(Place::lat).average().orElseThrow();
        double lng = border.stream().mapToDouble(Place::lng).average().orElseThrow();
        assertThat(REGIONS.of(new Place(lat, lng))).isEqualTo("85bcc223fffffff");
    }
}
