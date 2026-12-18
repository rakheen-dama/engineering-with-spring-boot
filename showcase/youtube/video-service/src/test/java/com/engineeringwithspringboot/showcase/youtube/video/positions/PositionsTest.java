package com.engineeringwithspringboot.showcase.youtube.video.positions;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.video.support.Contract;
import com.engineeringwithspringboot.showcase.youtube.video.support.Together;
import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Which report counts, and where somebody picks up (contracts/positions.md and its vectors). */
class PositionsTest extends WholeTest {

    @Autowired
    Flusher flusher;

    @BeforeEach
    void nobodyWatched() {
        flusher.flush();
        jdbc.sql("DELETE FROM positions").update();
    }

    static Stream<Arguments> cases() {
        return Contract.vectors("positions").required("cases").valueStream().flatMap(v -> Stream.of(
                Arguments.of(v.required("name").asString(), true, v), Arguments.of(v.required("name").asString(), false, v)));
    }

    @ParameterizedTest(name = "{0}, Redis has it: {1}")
    @MethodSource("cases")
    void vectors(String name, boolean inRedis, JsonNode vector) {
        var clip = clips.ready("mara");
        stored(clip, vector.required("stored"), inRedis);
        JsonNode last = null;
        for (var report : vector.required("reports")) {
            var answer = api.report("ines", clip, report.required("viewing").asLong(), report.required("order").asLong(),
                    report.required("position").asDouble());
            Contract.fits("put", "/api/clips/{id}/position", answer);
            assertThat(answer.text("result")).as("%s: %s", name, report).isEqualTo(report.required("result").asString());
            assertThat(answer.body().required("position").asDouble()).isEqualTo(report.required("positionAfter").asDouble());
            assertThat(answer.facts()).containsExactly("position-" + answer.text("result"));
            last = report;
        }
        flusher.flush();
        assertThat(jdbc.sql("SELECT position FROM positions WHERE person = 'ines' AND clip_id = ?").param(clip)
                .query(Double.class).single()).as("and Postgres the same").isEqualTo(last.required("positionAfter").asDouble());
    }

    private void stored(UUID clip, JsonNode stored, boolean inRedis) {
        if (!stored.isNull()) {
            jdbc.sql("INSERT INTO positions VALUES ('ines', ?, ?, ?, ?, now())").params(clip, stored.get(0).asLong(),
                    stored.get(1).asLong(), stored.get(2).asDouble()).update();
            if (inRedis) {
                redis().commands().hset("position:" + clip + ":ines", Map.of("viewing", stored.get(0).asString(),
                        "order", stored.get(1).asString(), "position", stored.get(2).asString(), "at", "1000"));
            }
        }
    }

    @Test
    void whereAViewingStarts() {
        var clip = clips.ready("mara");
        for (var v : Contract.vectors("positions").required("startAt")) {
            jdbc.sql("DELETE FROM positions").update();
            if (!v.required("stored").isNull()) {
                jdbc.sql("INSERT INTO positions VALUES ('wil', ?, 1, 1, ?, now())").params(clip, v.required("stored").asDouble()).update();
            }
            var viewing = api.post("wil", "/api/clips/" + clip + "/viewings", null);
            Contract.fits("post", "/api/clips/{id}/viewings", viewing);
            assertThat(viewing.body().required("startAt").asDouble()).as("%s", v).isEqualTo(v.required("startAt").asDouble());
            assertThat(api.get("wil", "/api/positions").body().required("items").size())
                    .as("offered on the shelf: %s", v).isEqualTo(v.required("startAt").asDouble() > 0 ? 1 : 0);
        }
    }

    /** Opening a clip stops nobody: the other device goes on until this one reports. */
    @Test
    void twoDevices() {
        var clip = clips.ready("mara");
        long first = open("ines", clip);
        assertThat(api.report("ines", clip, first, 1, 40).text("result")).isEqualTo("saved");
        long second = open("ines", clip);
        assertThat(second).isGreaterThan(first);
        assertThat(api.report("ines", clip, first, 2, 45).text("result")).isEqualTo("saved");
        assertThat(api.report("ines", clip, second, 1, 46).text("result")).isEqualTo("saved");
        var superseded = api.report("ines", clip, first, 3, 50);
        assertThat(superseded.text("result")).isEqualTo("superseded");
        assertThat(superseded.fact("position-superseded"))
                .isEqualTo("report ignored: viewing %d is newer than %d".formatted(second, first));
        assertThat(api.report("wil", clip, 1, 1, 7).text("result")).as("somebody else's is their own").isEqualTo("saved");
        assertThat(api.report("wil", clip, 1, 1, 7).fact("position-late"))
                .isEqualTo("report ignored: report 1 of this viewing was here first");
    }

    @Test
    void everyViewingHasItsOwnNumber() {
        var clip = clips.ready("mara");
        var numbers = Together.run(30, i -> open(i % 2 == 0 ? "ines" : "wil", clip));
        assertThat(new HashSet<>(numbers)).hasSize(30);
        assertThat(open("ines", clip)).isGreaterThan(numbers.stream().max(Long::compare).orElseThrow());
    }

    /** However they arrive: the last of the newest viewing counts, in Redis and in Postgres. */
    @Test
    void reportsThatOvertakeEachOther() {
        for (int round = 0; round < 10; round++) {
            var clip = clips.ready("mara");
            Together.run(40, i -> {
                if (i % 13 == 0) {
                    flusher.flush();
                }
                return api.report("ines", clip, 1 + i / 20, 1 + i % 20, i);
            });
            flusher.flush();
            assertThat(redis().commands().hget("position:" + clip + ":ines", "position")).isEqualTo("39.0");
            assertThat(jdbc.sql("SELECT position FROM positions WHERE clip_id = ?").param(clip).query(Double.class).single())
                    .isEqualTo(39);
        }
    }

    /** Gap 16. */
    @Test
    void thereIsNoPositionInAClipThatIsntThere() {
        var unknown = UUID.randomUUID();
        var waiting = clips.in("processing", "mara");
        isProblem(api.report("ines", unknown, 1, 1, 5), 404, "not-found");
        isProblem(api.report("mara", waiting, 1, 1, 5), 404, "not-found");
        assertThat(redis().commands().exists("position:" + unknown + ":ines", "position:" + waiting + ":mara")).isZero();

        var clip = clips.ready("mara");
        assertThat(api.report("ines", clip, 1, 1, 100_000).body().required("position").asDouble()).isEqualTo(90);
        assertThat(redis().commands().hget("position:" + clip + ":ines", "position")).isEqualTo("90.0");
        isProblem(api.report("ines", clip, 1, 2, -1), 400, "invalid-request");
        isProblem(api.report("ines", clip, 0, 1, 1), 400, "invalid-request");
        isProblem(api.report("ines", clip, 1, 9007199254740992L, 1), 400, "invalid-request");
        isProblem(api.put("ines", "/api/clips/" + clip + "/position", "{\"viewing\":1,\"order\":2,\"position\":\"5\"}"), 400,
                "invalid-request");
        isProblem(api.put("ines", "/api/clips/" + clip + "/position", "{\"viewing\":1,\"order\":2}"), 400, "invalid-request");
    }

    /** Numbers up to the largest a browser keeps exact are compared exactly. */
    @Test
    void largeNumbersStayApart() {
        var clip = clips.ready("mara");
        long largest = 9007199254740991L;
        assertThat(api.report("ines", clip, largest - 1, largest, 10).text("result")).isEqualTo("saved");
        assertThat(api.report("ines", clip, largest, largest - 1, 20).text("result")).isEqualTo("saved");
        assertThat(api.report("ines", clip, largest, largest, 30).text("result")).isEqualTo("saved");
        assertThat(api.report("ines", clip, largest, largest - 1, 20).text("result")).isEqualTo("late");
        flusher.flush();
        assertThat(jdbc.sql("SELECT ordering FROM positions WHERE clip_id = ?").param(clip).query(Long.class).single())
                .isEqualTo(largest);
    }

    @Test
    void whatToPickUpIsAsNewAsRedisKnows() {
        var first = clips.ready("mara");
        var second = clips.ready("tomas");
        var finished = clips.ready("tomas");
        api.report("ines", first, 1, 1, 30);
        api.report("ines", second, 2, 1, 40);
        api.report("ines", finished, 3, 1, 89);
        flusher.flush();

        var saved = api.get("ines", "/api/positions");
        Contract.fits("get", "/api/positions", saved);
        assertThat(saved.facts()).containsExactly("position-from-redis");
        assertThat(saved.body().at("/items/0/clip/id").asString()).as("reported last").isEqualTo(second.toString());
        assertThat(saved.body().at("/items/1/position").asDouble()).isEqualTo(30);
        assertThat(saved.body().required("items")).hasSize(2);

        api.report("ines", first, 1, 2, 35);                             // Postgres doesn't know any of these yet
        api.report("ines", second, 2, 2, 88);
        api.report("ines", finished, 3, 2, 20);
        var items = api.get("ines", "/api/positions").body().required("items");
        assertThat(items).hasSize(2);
        assertThat(items.get(0).at("/clip/id").asString()).isEqualTo(finished.toString());
        assertThat(items.get(1).required("position").asDouble()).isEqualTo(35);
        assertThat(api.get("wil", "/api/positions").body().required("items")).isEmpty();
    }

    @Test
    void atMostTwelveToPickUp() {
        for (int i = 0; i < 14; i++) {
            api.report("ines", clips.ready("mara"), 1, 1, 10 + i);
        }
        flusher.flush();
        var items = api.get("ines", "/api/positions").body().required("items");
        assertThat(items).hasSize(12);
        assertThat(items.get(0).required("position").asDouble()).isEqualTo(23);
    }

    private long open(String person, UUID clip) {
        return api.post(person, "/api/clips/" + clip + "/viewings", null).body().required("viewing").asLong();
    }
}
