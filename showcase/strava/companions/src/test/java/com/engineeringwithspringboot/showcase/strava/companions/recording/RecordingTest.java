package com.engineeringwithspringboot.showcase.strava.companions.recording;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.strava.companions.recording.StateChange.State;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class RecordingTest {

    private static final Instant START = Instant.parse("2026-12-01T07:00:00Z");

    static List<JsonNode> figures() throws Exception {
        return JsonMapper.shared().readTree(Files.readString(Path.of("../contracts/vectors/figures.json"))).get("cases").valueStream().toList();
    }

    /** One thing after the other, as it happened; at the same moment: going on, then the point, then stopping. */
    @ParameterizedTest
    @MethodSource("figures")
    void theFiguresAreTheContracts(JsonNode vector) {
        record Happening(long at, int order, Runnable what) {
        }
        var states = vector.get("states").valueStream().map(s -> new StateChange(State.valueOf(s.get("state").asString()),
                Instant.parse(s.get("at").asString()))).toList();
        var recording = new Recording(UUID.randomUUID(), "ada", Type.RIDE, false, states.getFirst().at());
        var happenings = new ArrayList<Happening>();
        states.stream().skip(1).forEach(s -> happenings.add(new Happening(s.at().toEpochMilli(), s.state() == State.STARTED ? 0 : 2,
                () -> recording.press(s.state(), s.at()))));
        var points = vector.get("points");
        for (int i = 0; i < points.get("at").size(); i++) {
            var point = new Point(points.get("lat").get(i).asDouble(), points.get("lon").get(i).asDouble(), points.get("at").get(i).asLong());
            happenings.add(new Happening(point.at(), 1, () -> recording.take(point)));
        }
        happenings.stream().sorted(Comparator.comparingLong(Happening::at).thenComparingInt(Happening::order)).forEach(h -> h.what().run());

        var until = vector.hasNonNull("until") ? Instant.parse(vector.get("until").asString()) : recording.lastEntry();
        assertThat(recording.distanceMeters()).isEqualTo(vector.at("/expected/distanceMeters").asInt());
        assertThat(recording.movingSeconds(until)).isEqualTo(vector.at("/expected/movingSeconds").asInt());
    }

    @Test
    void positionsThatAreNotTaken() {
        var recording = new Recording(UUID.randomUUID(), "ada", Type.RUN, false, START);
        assertThat(recording.take(at(-1))).as("before the start").isFalse();
        assertThat(recording.take(at(0))).isTrue();
        assertThat(recording.take(at(0))).as("the same again").isFalse();
        assertThat(recording.take(at(999))).as("less than 1 s later").isFalse();
        assertThat(recording.take(at(1_000))).isTrue();
        recording.press(State.PAUSED, START.plusMillis(5_000));
        assertThat(recording.take(at(6_000))).as("paused").isFalse();
        recording.press(State.STARTED, START.plusMillis(9_000));
        assertThat(recording.take(at(8_999))).as("from before the button").isFalse();
        assertThat(recording.take(at(9_000))).isTrue();
        assertThat(recording.size()).isEqualTo(3);
    }

    @Test
    void aClockThatWasSetBackDoesNotTurnTheOrderRound() {
        var recording = new Recording(UUID.randomUUID(), "ada", Type.RUN, false, START);
        recording.take(at(10_000));
        assertThat(recording.press(State.STARTED, START.plusSeconds(11))).as("means nothing now").isFalse();
        assertThat(recording.press(State.COMPLETE, START.minusSeconds(3600))).isTrue();
        assertThat(recording.states().getLast().at()).isEqualTo(START.plusSeconds(10));
        assertThat(recording.press(State.COMPLETE, START.plusSeconds(20))).isFalse();
        assertThat(recording.press(State.PAUSED, START.plusSeconds(20))).isFalse();
    }

    private static Point at(long millis) {
        return new Point(54.6, -3.1, START.toEpochMilli() + millis);
    }
}
