package com.engineeringwithspringboot.showcase.strava.activity.activities;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.strava.activity.activities.StateChange.State;
import com.engineeringwithspringboot.showcase.strava.activity.routes.Points;
import com.engineeringwithspringboot.showcase.strava.activity.support.Contract;
import com.engineeringwithspringboot.showcase.strava.activity.support.InvalidInput;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.JsonNode;

/** contracts/vectors, which the phones are tested against too: both sides compute the same. */
class VectorsTest {

    static Points points(JsonNode p) {
        return new Points(p.get("lat").valueStream().mapToDouble(JsonNode::asDouble).toArray(),
                p.get("lon").valueStream().mapToDouble(JsonNode::asDouble).toArray(),
                p.get("at").valueStream().mapToLong(JsonNode::asLong).toArray());
    }

    @TestFactory
    List<DynamicTest> figures() {
        return Contract.vectors("figures").get("cases").valueStream().filter(c -> !c.has("until"))
                .map(c -> DynamicTest.dynamicTest(c.get("name").asString(), () -> {
                    var states = new ArrayList<StateChange>();
                    c.get("states").forEach(s -> states.add(new StateChange(State.valueOf(s.get("state").asString()),
                            Instant.parse(s.get("at").asString()))));
                    var expected = c.get("expected");
                    assertThat(Figures.of(points(c.get("points")), states)).isEqualTo(new Figures(expected.get("distanceMeters").asLong(),
                            expected.get("movingSeconds").asInt(), expected.get("elapsedSeconds").asInt()));
                })).toList();
    }

    /** From one side of the earth to the other and back, 25,000 times: more metres than an int holds. */
    @Test
    void farTooFar() {
        int n = 50_000;
        var lon = IntStream.range(0, n).mapToDouble(i -> i % 2 == 0 ? 0 : 180).toArray();
        var points = new Points(new double[n], lon, IntStream.range(0, n).mapToLong(i -> i).toArray());
        var states = List.of(new StateChange(State.STARTED, Instant.EPOCH), new StateChange(State.COMPLETE, Instant.EPOCH.plusSeconds(60)));
        assertThat(Figures.of(points, states).distanceMeters()).isBetween(1_000_000_000_000L, 1_001_000_000_000L);
    }

    @Test
    void outline() {
        Contract.vectors("outline").get("cases").forEach(c -> {
            int n = c.get("points").asInt();
            var numbers = IntStream.range(0, n).mapToDouble(i -> i).toArray();
            var outline = Outline.of(new Points(numbers, numbers, new long[n]));
            var picked = c.get("picked").valueStream().mapToDouble(JsonNode::asDouble).toArray();
            assertThat(outline.lat()).as("of %d points", n).isEqualTo(picked);
            assertThat(outline.lon()).isEqualTo(picked);
        });
    }

    @Test
    void dates() {
        var now = Instant.parse("2026-12-01T08:00:00.123Z");
        var times = new PhoneTimes(InstantSource.fixed(now));
        Contract.vectors("saving").get("dates").get("cases").forEach(c -> {
            var at = now.plusMillis(c.get("fromNowMs").asLong());
            var id = new UUID(at.toEpochMilli() << 16 | 0x7000, 0x8000_0000_0000_0000L).toString();
            if (c.get("accepted").asBoolean()) {
                assertThatCode(() -> times.check("at", at)).as("%s", c).doesNotThrowAnyException();
                assertThatCode(() -> times.checkId(id)).as("%s", c).doesNotThrowAnyException();
            } else {
                assertThatThrownBy(() -> times.check("at", at)).as("%s", c).isInstanceOf(InvalidInput.class);
                assertThatThrownBy(() -> times.checkId(id)).as("%s", c).isInstanceOf(InvalidInput.class);
            }
        });
    }

    @Test
    void anIdIsAUuidV7InSmallLetters() {
        assertThat(PhoneTimes.readId("01a23067-3580-7000-8000-00000000a0da")).isNotNull();
        for (var other : List.of("01A23067-3580-7000-8000-00000000A0DA", "01a23067-3580-4000-8000-00000000a0da",
                "01a23067-3580-7000-c000-00000000a0da", "1-1-7000-8000-1", "", "x")) {
            assertThat(PhoneTimes.readId(other)).as(other).isNull();
        }
    }
}
