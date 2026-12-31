package com.engineeringwithspringboot.showcase.uber.city.phone;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.city.map.Place;
import com.engineeringwithspringboot.showcase.uber.city.support.Api;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Second by second against contracts/vectors/pings.json: the lesson's hour, and what follows a ping that nobody heard (gap 8). */
class PingsTest {

    @Test
    void theVectors() throws IOException {
        var cases = Api.JSON.readTree(Files.readString(Path.of("../contracts/vectors/pings.json"))).get("cases");
        assertThat(cases).hasSize(11);
        for (var v : cases) {
            var speeds = new ArrayList<Double>(List.of(0.0));
            v.get("legs").forEach(leg -> {
                for (int i = 0; i < leg.get("seconds").asInt(); i++) {
                    speeds.add(leg.get("metresPerSecond").asDouble());
                }
            });
            var pings = new Pings();
            var here = new Place(-26.2041, 28.0473);
            Place heard = null;
            int heardAt = 0;
            var sentAt = new ArrayList<Integer>();
            double worst = 0;
            int silence = 0;
            for (int second = 0; second < speeds.size(); second++) {
                here = here.plus(0, speeds.get(second));
                if (pings.due(second * 1_000L, here, speeds.get(second))) {
                    boolean taken = taken(v, second);
                    pings.sent(second * 1_000L, here, taken);
                    sentAt.add(second);
                    if (taken) {
                        heard = here;
                        heardAt = second;
                    }
                }
                if (heard != null) {
                    worst = Math.max(worst, heard.metresTo(here));
                    silence = Math.max(silence, second - heardAt);
                }
            }
            var name = v.get("name").asString();
            if (v.has("sentAt")) {
                assertThat(sentAt).as(name).isEqualTo(v.get("sentAt").valueStream().map(JsonNode::asInt).toList());
            }
            assertThat(sentAt).as(name).hasSize(v.get("pings").asInt());
            assertThat(Math.round(worst)).as("metres off: %s", name).isEqualTo(v.get("worstMetres").asLong());
            assertThat(silence).as("silence: %s", name).isEqualTo(v.get("longestSilence").asInt());
        }
    }

    private static boolean taken(JsonNode v, int second) {
        return v.get("notHeard").valueStream().noneMatch(gap -> second >= gap.get("from").asInt() && second <= gap.get("to").asInt());
    }
}
