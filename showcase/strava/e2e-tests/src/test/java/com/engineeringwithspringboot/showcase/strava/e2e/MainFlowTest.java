package com.engineeringwithspringboot.showcase.strava.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.DoubleStream;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;

/**
 * The main flow once, through every part: the companions introduce themselves, one is followed on her way and her run is saved;
 * then a ride is saved, read by a friend, counted on the boards, corrected and deleted. What goes wrong on the way is each
 * service's tests' and the journeys' business (qa/).
 */
class MainFlowTest {

    @Test
    void fromAFriendsRunToTheBoards(@TempDir Path phones) {
        try (var fellmark = new Fellmark(phones).start()) {
            var ada = new Caller(fellmark.url(), "ada");
            var ben = new Caller(fellmark.url(), "ben");
            var cleo = new Caller(fellmark.url(), "cleo");
            await().atMost(Duration.ofMinutes(1)).until(() -> ada.get("/api/system/health").required("status").asString().equals("UP"));
            theServicesOfferWhatTheContractSays(ada);

            await().atMost(Duration.ofMinutes(2)).until(() -> companions(ada).required("seeded").asBoolean());
            assertThat(ada.get("/api/people").required("items")).hasSize(8);
            assertThat(friends(ada)).containsExactly("ben friends", "dunja friends", "emil friends", "goran asks-you");
            assertThat(ada.get("/api/feed").required("items")).as("ten days of her friends").isNotEmpty();

            followDunja(ada, cleo);
            saveCorrectAndDelete(ada, ben, cleo);
        }
    }

    /** Every public operation is in its owner's docs, and nothing else is. */
    private static void theServicesOfferWhatTheContractSays(Caller anybody) {
        Map<String, Map<String, Map<String, ?>>> contract = new Yaml().load(contract());
        for (var service : List.of("activity-service", "live-service", "leaderboard-service", "companions")) {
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

    private static String contract() {
        try {
            return Files.readString(Path.of("../contracts/openapi/public-api.yaml"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static JsonNode companions(Caller anybody) {
        return anybody.get("/api/companions");
    }

    private static List<String> friends(Caller who) {
        return who.get("/api/friends").required("items").valueStream()
                .map(friend -> friend.at("/athlete/athleteId").asString() + " " + friend.required("status").asString()).sorted().toList();
    }

    /** Dunja goes out, her friend sees each point once, a stranger nothing; called back, her run is in the feed. */
    private static void followDunja(Caller friend, Caller stranger) {
        var activity = friend.ask(201, "POST", "/api/companions/dunja/outing", Map.of("minutes", 5)).at("/outing/activityId").asString();
        await().atMost(Duration.ofSeconds(15)).until(() -> friend.get("/api/live").required("items").valueStream()
                .anyMatch(out -> out.required("activityId").asString().equals(activity)));
        stranger.ask(404, "GET", "/api/athletes/dunja/live", null);

        var seen = new ArrayList<Integer>();
        var cursor = new String[] {""};
        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofSeconds(1)).until(() -> {
            follow(friend, activity, cursor, seen);
            return seen.size() >= 3;
        });
        friend.ask(204, "DELETE", "/api/companions/dunja/outing", null);
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofSeconds(1)).until(() ->
                follow(friend, activity, cursor, seen).required("state").asString().equals("FINISHED"));

        var saved = await().atMost(Duration.ofSeconds(15)).until(() -> newest(friend, "friends"),
                newest -> newest.required("activityId").asString().equals(activity));
        assertThat(saved.required("type").asString()).isEqualTo("RUN");
        assertThat(seen).as("every point came exactly once")
                .containsExactlyInAnyOrderElementsOf(IntStream.range(0, saved.required("points").asInt()).boxed().toList());
        await().atMost(Duration.ofSeconds(10)).until(() -> companions(friend).required("items").valueStream()
                .allMatch(companion -> companion.required("unsaved").asInt() == 0));
    }

    private static JsonNode follow(Caller friend, String activity, String[] cursor, List<Integer> seen) {
        var view = friend.get("/api/athletes/dunja/live" + cursor[0]);
        assertThat(view.required("activityId").asString()).isEqualTo(activity);
        view.at("/points/seq").forEach(seq -> seen.add(seq.asInt()));
        cursor[0] = "?activity=" + activity + "&since=" + view.required("next").asLong();
        return view;
    }

    /** 1,500 points with a pause, the second chunk late. */
    private static void saveCorrectAndDelete(Caller ada, Caller friend, Caller stranger) {
        var start = Instant.now().minus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);
        var id = new UUID(start.toEpochMilli() << 16 | 0x7ada, 0x8000_0000_0000_0adaL);
        var address = "/api/athletes/ada/activities/" + id;
        var complete = Map.of("type", "RIDE", "points", 1_500, "states", List.of(
                state("STARTED", start), state("PAUSED", start.plusSeconds(1_999)), state("STARTED", start.plusSeconds(2_000)),
                state("COMPLETE", start.plusSeconds(3_000))));
        var boards = new Boards(ada);
        int rides = metresInHerFeed(ada, "RIDE");                        // ten days of history
        int runs = metresInHerFeed(ada, "RUN");
        boards.await15SecondsFor(rides, runs);

        ada.ask(204, "PUT", address + "/points/0", points(start, 0, 1_000));
        var missing = ada.ask(409, "PUT", address, complete);
        assertThat(missing.required("code").asString()).isEqualTo("points-missing");
        assertThat(missing.required("missingFrom").asInt()).isEqualTo(1_000);
        ada.ask(404, "GET", address, null);
        ada.ask(204, "PUT", address + "/points/1000", points(start, 1_000, 1_500));
        var saved = ada.ask(200, "PUT", address, complete);
        assertThat(ada.ask(200, "PUT", address, complete).required("version")).as("again").isEqualTo(saved.required("version"));

        int distance = saved.required("distanceMeters").asInt();
        assertThat(distance).as("1,498 steps of 16 m: the one across the pause doesn't count").isBetween(23_900, 24_040);
        assertThat(saved.required("movingSeconds").asInt()).isEqualTo(2_999);
        assertThat(saved.required("elapsedSeconds").asInt()).isEqualTo(3_000);

        assertThat(friend.get(address).required("distanceMeters").asInt()).isEqualTo(distance);
        assertThat(friend.get("/api/feed").required("items").valueStream().map(one -> one.required("activityId").asString())).contains(id.toString());
        assertThat(friend.get(address + "/route").at("/points/at")).hasSize(1_500);
        stranger.ask(404, "GET", address, null);
        friend.ask(403, "PUT", address, complete);

        boards.await15SecondsFor(rides + distance, runs);
        ada.ask(200, "PATCH", address, Map.of("type", "RUN"));
        boards.await15SecondsFor(rides, runs + distance);
        ada.ask(204, "DELETE", address, null);
        boards.await15SecondsFor(rides, runs);
        friend.ask(404, "GET", address, null);
        assertThat(ada.ask(200, "PUT", address, complete).required("state").asString()).as("the phone hears it once more").isEqualTo("DELETED");
    }

    private static JsonNode newest(Caller who, String of) {
        return who.get("/api/feed?of=" + of + "&limit=1").at("/items/0");
    }

    private static int metresInHerFeed(Caller who, String type) {
        return who.get("/api/feed?of=me&limit=50").required("items").valueStream().filter(one -> one.required("type").asString().equals(type))
                .mapToInt(one -> one.required("distanceMeters").asInt()).sum();
    }

    private static Map<String, String> state(String state, Instant at) {
        return Map.of("state", state, "at", at.toString());
    }

    /** North from Keswick, 16 m every 2 s. */
    private static Map<String, Object> points(Instant start, int from, int to) {
        return Map.of("lat", DoubleStream.iterate(from, i -> i < to, i -> i + 1).map(i -> Math.round((54.6 + i * 16 / 111_195.0) * 1e6) / 1e6).toArray(),
                "lon", DoubleStream.generate(() -> -3.1347).limit(to - from).toArray(),
                "at", LongStream.range(from, to).map(i -> start.toEpochMilli() + i * 2_000).toArray());
    }
}
