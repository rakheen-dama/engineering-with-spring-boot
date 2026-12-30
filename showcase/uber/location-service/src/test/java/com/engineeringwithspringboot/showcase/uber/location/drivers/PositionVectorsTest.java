package com.engineeringwithspringboot.showcase.uber.location.drivers;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.location.drivers.Positions.Whereabouts;
import com.engineeringwithspringboot.showcase.uber.location.drivers.Search.Asked;
import com.engineeringwithspringboot.showcase.uber.location.regions.Place;
import com.engineeringwithspringboot.showcase.uber.location.regions.Regions;
import com.engineeringwithspringboot.showcase.uber.location.support.Contract;
import com.engineeringwithspringboot.showcase.uber.location.support.Ground;
import com.engineeringwithspringboot.showcase.uber.location.support.LocationTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** contracts/vectors/positions.json: the scripts in every order in which they can overtake each other. */
class PositionVectorsTest extends LocationTest {

    @Autowired
    Positions positions;
    @Autowired
    Regions regions;

    static Stream<JsonNode> cases() {
        return Contract.vectors("positions").required("cases").valueStream();
    }

    @ParameterizedTest
    @MethodSource("cases")
    void inThisOrder(JsonNode c) {
        var driver = somebody("dee");
        var a = somewhere();
        var places = Map.of("A", a, "B", Ground.from(a, 60_000, 0));
        for (var step : c.required("scripts")) {
            run(driver, step, places);
        }
        var found = new TreeMap<String, Long>();
        places.forEach((name, place) -> {
            var region = regions.of(place);
            int shard = positions.shard(region);
            positions.search(shard, List.of(new Asked(region, shard)), place, 1_000, 10, Instant.ofEpochMilli(20_000))
                    .forEach(seen -> found.put(name, seen.at()));
        });
        var promised = new TreeMap<String, Long>();
        c.required("found").properties().forEach(f -> promised.put(f.getKey(), f.getValue().asLong()));
        assertThat(found).as(c.required("name").asString()).isEqualTo(promised);
    }

    private void run(String driver, JsonNode step, Map<String, Place> places) {
        var place = places.get(step.path("region").asString(""));
        var region = place == null ? null : regions.of(place);
        var session = step.path("session").asString("");
        long at = step.path("at").asLong(0);
        switch (step.required("run").asString()) {
            case "ping" -> positions.ping(driver, session, step.required("seq").asLong(), place, region, at);
            case "index" -> positions.index(driver, new Whereabouts(region, place, at, session));
            case "remove" -> {
                if (step.required("before").isNull()) {
                    positions.remove(driver, region);
                } else {
                    positions.removeIfSeenBefore(driver, region, step.required("before").asLong());
                }
            }
            case "busy" -> positions.busy(driver, step.required("busy").asInt() == 1, step.required("version").asLong());
            case "off" -> positions.off(driver, session);
            case "gone" -> positions.gone(driver, session, region);
            default -> throw new IllegalArgumentException(step.toString());
        }
    }
}
