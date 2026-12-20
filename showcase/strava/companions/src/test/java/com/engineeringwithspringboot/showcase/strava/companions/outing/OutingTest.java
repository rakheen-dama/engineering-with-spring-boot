package com.engineeringwithspringboot.showcase.strava.companions.outing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.companions.support.App;
import com.engineeringwithspringboot.showcase.strava.companions.support.PublicApi;
import com.engineeringwithspringboot.showcase.strava.companions.support.PublicApi.Reply;
import com.engineeringwithspringboot.showcase.strava.companions.support.PublicApi.Request;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;

/** Companions on their way, in real time: sent out, called back, cut short. */
class OutingTest {

    private static final String DUNJA = "/api/companions/dunja/outing";
    private static final String EMIL = "/api/companions/emil/outing";

    private final PublicApi api = new PublicApi();
    private App app;

    @TempDir
    Path folder;

    @BeforeEach
    void start() {
        app = new App(api, folder.resolve("phones"), "--companions.history-days=0").seeded();
        api.requests.clear();
    }

    @AfterEach
    void close() {
        app.close();
        api.close();
    }

    @Test
    void outLiveCalledBackAndSaved() {
        var before = Instant.now().minusMillis(1);
        var sent = app.send("POST", EMIL, "{\"minutes\":2}");
        assertThat(sent.statusCode()).isEqualTo(201);
        assertThat(sent.body()).startsWith("{\"athlete\":{\"athleteId\":\"emil\",\"name\":\"Emil\",\"country\":\"NO\"},\"type\":\"RIDE\",\"outing\":{");
        var outing = app.companion("emil").get("outing");
        var startedAt = Instant.parse(outing.get("startedAt").asString());
        assertThat(startedAt).isBetween(before, Instant.now());
        assertThat(Instant.parse(outing.get("endsAt").asString())).isEqualTo(startedAt.plusSeconds(120));
        assertThat(app.companion("goran").get("outing").isNull()).isTrue();

        await().atMost(Duration.ofSeconds(15)).until(() -> app.companion("emil").at("/outing/points").asInt() >= 3);      // 4 s
        assertThat(app.companion("emil").at("/outing/distanceMeters").asInt()).isBetween(25, 60);
        assertThat(app.send("DELETE", EMIL, null).statusCode()).isEqualTo(204);

        var saved = saved("emil", outing.get("activityId").asString());
        assertThat(saved.complete().get("type").asString()).isEqualTo("RIDE");
        assertThat(saved.at()).startsWith(startedAt.toEpochMilli(), startedAt.toEpochMilli() + 2_000, startedAt.toEpochMilli() + 4_000);
        await().until(() -> live("emil").getLast().get("state").asString().equals("FINISHED"));
        assertThat(live("emil").stream().flatMap(update -> update.at("/points/seq").valueStream()).map(JsonNode::asInt))
                .as("each point once").containsExactlyElementsOf(IntStream.range(0, saved.at().size()).boxed().toList());
        await().until(() -> app.companion("emil").get("unsaved").asInt() == 0 && journals().isEmpty());
        assertThat(app.companion("emil").get("outing").isNull()).isTrue();
        assertThat(app.send("DELETE", EMIL, null).statusCode()).as("not out any more").isEqualTo(204);
    }

    @Test
    void atItsEndItComesHomeByItself() {
        var phones = app.context.getBean(Phones.class);
        phones.of("emil").sendOut(Duration.ofSeconds(4));
        var id = app.companion("emil").at("/outing/activityId").asString();

        var saved = saved("emil", id);

        assertThat(saved.at()).hasSize(3);
        var states = saved.complete().get("states");
        assertThat(Duration.between(Instant.parse(states.get(0).get("at").asString()), Instant.parse(states.get(1).get("at").asString())))
                .isEqualTo(Duration.ofSeconds(4));
    }

    @Test
    void sentOutByEverybodyAtOnceItGoesOnce() throws Exception {
        var together = new CyclicBarrier(8);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var answers = IntStream.range(0, 8).mapToObj(i -> threads.submit(() -> {
                together.await(10, TimeUnit.SECONDS);
                return app.send("POST", DUNJA, "{\"minutes\":60}");
            })).toList();
            int out = 0;
            for (var answer : answers) {
                var response = answer.get(20, TimeUnit.SECONDS);
                if (response.statusCode() == 201) {
                    out++;
                } else {
                    assertThat(response.statusCode()).isEqualTo(409);
                    assertThat(response.body()).contains("\"code\":\"already-out\"", "\"detail\":\"Already out.\"");
                }
            }
            assertThat(out).isEqualTo(1);
        }
        assertThat(journals()).hasSize(1);
    }

    /** The phone dies on the way: the activity ends with the last entry of its journal, is saved, and friends hear the end. */
    @Test
    void cutShortByACrash() {
        app.send("POST", EMIL, "{\"minutes\":10}");
        var id = app.companion("emil").at("/outing/activityId").asString();
        await().atMost(Duration.ofSeconds(30)).until(() -> Files.readString(journals().getFirst()).lines().filter(l -> l.startsWith("P")).count() >= 5);
        var asItDied = App.asItIsNow(folder.resolve("phones"), folder.resolve("died"));
        app.close();
        assertThat(api.saved).isEmpty();
        api.requests.clear();

        app = new App(api, asItDied, "--companions.history-days=0");

        var saved = saved("emil", id);
        assertThat(saved.at()).hasSizeGreaterThanOrEqualTo(5);
        assertThat(Instant.parse(saved.complete().at("/states/1/at").asString()).toEpochMilli()).isEqualTo(saved.at().getLast());
        await().until(() -> !live("emil").isEmpty());
        assertThat(live("emil")).singleElement().satisfies(update -> assertThat(update.get("state").asString()).isEqualTo("FINISHED"));
        await().until(() -> app.companion("emil").get("unsaved").asInt() == 0);
        assertThat(app.companion("emil").get("outing").isNull()).isTrue();
    }

    /** Stopped in an orderly way: not even the last seconds are lost. */
    @Test
    void stoppedOnTheWay() {
        app.send("POST", EMIL, "{\"minutes\":10}");
        var id = app.companion("emil").at("/outing/activityId").asString();
        await().atMost(Duration.ofSeconds(10)).until(() -> app.companion("emil").at("/outing/points").asInt() == 2);
        app.close();

        app = new App(api, folder.resolve("phones"), "--companions.history-days=0");

        assertThat(saved("emil", id).at()).hasSize(2);
    }

    /** The server had saved it, and the phone died before it heard: saved once more, which changes nothing. */
    @Test
    void cutShortAfterItWasSaved() {
        api.lose = request -> request.is("PUT", "/api/athletes/emil/activities/[^/]*");
        app.send("POST", EMIL, "{\"minutes\":10}");
        var id = app.companion("emil").at("/outing/activityId").asString();
        app.send("DELETE", EMIL, null);
        saved("emil", id);
        assertThat(app.companion("emil").get("unsaved").asInt()).as("it doesn't know").isEqualTo(1);
        app.close();
        api.lose = request -> false;

        app = new App(api, folder.resolve("phones"), "--companions.history-days=0");

        await().until(() -> app.companion("emil").get("unsaved").asInt() == 0 && journals().isEmpty());
        assertThat(api.saved).hasSize(1);
    }

    /** It stays on the phone, isn't sent again, also not after a restart, and the next one is saved as usual. */
    @Test
    void refusedForGood() {
        api.instead = request -> request.is("PUT", "/api/athletes/emil/.*") ? Reply.problem(400, "invalid-request") : null;
        app.send("POST", EMIL, "{\"minutes\":10}");
        app.send("DELETE", EMIL, null);
        await().until(() -> journals().size() == 1 && Files.readString(journals().getFirst()).endsWith("R invalid-request\n"));
        app.close();
        api.instead = request -> null;
        api.requests.clear();

        app = new App(api, folder.resolve("phones"), "--companions.history-days=0");
        assertThat(app.companion("emil").get("unsaved").asInt()).isEqualTo(1);
        app.send("POST", EMIL, "{\"minutes\":10}");
        var next = app.companion("emil").at("/outing/activityId").asString();
        app.send("DELETE", EMIL, null);
        saved("emil", next);

        assertThat(api.requests("PUT", "/api/athletes/emil/.*")).extracting(Request::path).allMatch(path -> path.contains(next));
        assertThat(app.companion("emil").get("unsaved").asInt()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"ada | {\"minutes\":5} | 404 | not-found", "nobody | {\"minutes\":5} | 404 | not-found",
            "dunja | {\"minutes\":0} | 400 | minutes", "dunja | {\"minutes\":61} | 400 | minutes", "dunja | {} | 400 | minutes",
            "dunja | {\"minutes\":1.5} | 400 | minutes", "dunja | {\"minutes\":\"5\"} | 400 | minutes", "dunja | {\"minutes\":5,\"x\":1} | 400 | x",
            "dunja | nonsense | 400 | body", "dunja | [] | 400 | body", "dunja | '' | 400 | body"})
    void whatIsNotPossible(String who, String body, int status, String says) {
        var answer = app.send("POST", "/api/companions/" + who + "/outing", body);
        assertThat(answer.statusCode()).isEqualTo(status);
        assertThat(answer.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(answer.body()).contains(status == 404 ? "\"code\":\"" + says + "\"" : "\"field\":\"" + says + "\"").doesNotContain("nonsense");
        assertThat(app.companions().toString()).doesNotContain("activityId");
        assertThat(app.send("DELETE", "/api/companions/ada/outing", null).statusCode()).isEqualTo(404);
    }

    private PublicApi.Saved saved(String who, String id) {
        await().atMost(Duration.ofSeconds(20)).until(() -> api.saved.containsKey(id));
        assertThat(api.saved.get(id).who()).isEqualTo(who);
        return api.saved.get(id);
    }

    private List<JsonNode> live(String who) {
        return api.requests("POST", "/api/athletes/" + who + "/live").stream().map(Request::body).toList();
    }

    private List<Path> journals() {
        try (var files = Files.list(folder.resolve("phones"))) {
            return files.filter(file -> file.toString().endsWith(".journal")).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
