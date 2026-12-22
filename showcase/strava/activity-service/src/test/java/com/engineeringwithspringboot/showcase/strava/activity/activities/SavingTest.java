package com.engineeringwithspringboot.showcase.strava.activity.activities;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.strava.activity.support.ActivityTest;
import com.engineeringwithspringboot.showcase.strava.activity.support.Api;
import com.engineeringwithspringboot.showcase.strava.activity.support.Contract;
import com.engineeringwithspringboot.showcase.strava.activity.support.Deadline;
import com.engineeringwithspringboot.showcase.strava.activity.support.Recording;
import com.engineeringwithspringboot.showcase.strava.activity.support.Together;
import java.io.IOException;
import java.net.Socket;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/** contracts/recording.md, "Saving", from a phone's side: the answers, and what is in the database afterwards. */
class SavingTest extends ActivityTest {

    private static final String ACTIVITY = "/api/athletes/{athleteId}/activities/{activityId}";

    /** J3: the second chunk is missing, then comes; completing twice changes nothing. */
    @Test
    void savedOnceWhateverIsRepeated() {
        var ada = athlete();
        var ride = Recording.run(1, 2_500, hoursAgo(10));
        Contract.fits("put", ACTIVITY + "/points/{first}", api.points(ada, ride, 0, 1_000).ok());
        api.points(ada, ride, 2_000, 500).ok();

        var missing = api.complete(ada, ride);
        missing.isProblem(409, "points-missing");
        assertThat(missing.number("missingFrom")).isEqualTo(1_000);
        Contract.fits("put", ACTIVITY, missing);
        assertThat(api.get(ada, "/api/feed?of=me").ids()).isEmpty();
        assertThat(activities(ada)).isZero();
        api.activity(ada, ada, ride.id()).isProblem(404, "not-found");

        api.points(ada, ride, 1_000, 1_000).ok();
        api.points(ada, ride, 1_000, 1_000).ok();
        var saved = api.complete(ada, ride).ok();
        Contract.fits("put", ACTIVITY, saved);
        assertThat(saved.number("points")).isEqualTo(2_500);
        assertThat(saved.number("version")).isEqualTo(1);
        assertThat(saved.fact("shard")).matches("shard [1-4] of 4");
        assertThat(saved.fact("saved")).matches("2500 points as [0-9]+\\.[0-9] KB, saved with one event in one transaction");

        var again = api.complete(ada, ride).ok();
        assertThat(again.number("version")).isEqualTo(1);
        assertThat(again.fact("saved")).isNull();
        assertThat(again.fact("saved-before")).isEqualTo("saved before: this request changed nothing");
        api.points(ada, ride, 0, 1_000).ok();
        assertThat(chunks(ada)).isZero();
        assertThat(activities(ada)).isEqualTo(1);
        assertOpens(ada, ride);
    }

    @TestFactory
    List<DynamicTest> chunksInAnyOrder() {
        return Contract.vectors("saving").get("cases").valueStream().map(c -> DynamicTest.dynamicTest(c.get("name").asString(), () -> {
            var ada = athlete();
            var start = hoursAgo(5);
            int points = c.get("points").asInt();
            int most = Math.max(points, c.get("chunks").valueStream().mapToInt(k -> k.get("first").asInt() + k.get("points").asInt()).max().orElse(0));
            var all = Recording.run(2, most, start);
            var run = new Recording(all.id(), "RUN", start, Arrays.copyOf(all.lat(), points), Arrays.copyOf(all.lon(), points),
                    Arrays.copyOf(all.at(), points));
            for (var chunk : c.get("chunks")) {
                api.points(ada, all, chunk.get("first").asInt(), chunk.get("points").asInt()).ok();
            }
            var answer = api.complete(ada, run);
            if (c.get("missingFrom").isNull()) {
                assertThat(answer.ok().number("points")).isEqualTo(points);
                assertOpens(ada, run);
            } else {
                answer.isProblem(409, "points-missing");
                assertThat(answer.number("missingFrom")).isEqualTo(c.get("missingFrom").asInt());
            }
        })).toList();
    }

    @TestFactory
    List<DynamicTest> whatIsRefused() {
        return Contract.vectors("saving").get("refused").get("cases").valueStream()
                .map(c -> DynamicTest.dynamicTest(c.get("name").asString(), () -> {
                    clock.set(Instant.parse("2026-12-01T07:05:00Z"));
                    var ada = athlete();
                    var path = Api.path(ada, Recording.id(Instant.parse("2026-12-01T07:00:00Z")));
                    var refusedAt = c.get("refusedAt").asString("");
                    var points = api.put(ada, path + "/points/0", c.get("points").toString());
                    assertThat(points.status()).as("%s", points.body()).isEqualTo(refusedAt.equals("points") ? 400 : 204);
                    if (refusedAt.equals("points")) {
                        points.isProblem(400, "invalid-request");
                        assertThat(chunks(ada)).isZero();
                        return;
                    }
                    var complete = api.put(ada, path, Recording.complete("RUN", c.at("/points/at").size(), c.get("states").toString()));
                    if (refusedAt.isEmpty()) {
                        complete.ok();
                    } else {
                        complete.isProblem(400, "invalid-request");
                        assertThat(complete.body().get("errors")).isNotEmpty();
                        assertThat(activities(ada)).isZero();
                    }
                    clock.real();
                })).toList();
    }

    /** J8.2: each with an id of its own, and nothing of them is kept. */
    @Test
    void impossibleDatesAreRefusedAndNothingIsKept() {
        var ada = athlete();
        var tomorrow = Recording.run(3, 10, Instant.now().plus(Duration.ofDays(1)));
        api.points(ada, tomorrow, 0, 10).isInvalid("activityId");
        api.complete(ada, tomorrow).isInvalid("activityId");
        api.points(ada, tomorrow.withId(Recording.id(hoursAgo(1))), 0, 10).isInvalid("points.at[0]");
        api.complete(ada, tomorrow.withId(Recording.id(hoursAgo(1)))).isInvalid("states[0].at");

        var now = Recording.run(4, 10, hoursAgo(1));
        api.put(ada, Api.path(ada, now.id()) + "/points/0", "{\"lat\":[1],\"lon\":[1],\"at\":[-62135596800000]}").isInvalid("points.at[0]");
        api.put(ada, Api.path(ada, now.id()) + "/points/0", "{\"lat\":[1,1],\"lon\":[1,1],\"at\":[" + now.at()[1] + "," + now.at()[0] + "]}")
                .isInvalid("points.at[1]");
        api.put(ada, Api.path(ada, now.id()), Recording.complete("RUN", 0,
                Recording.states("-999999999-01-01T00:00:00Z", "STARTED", now.start(), "COMPLETE"))).isInvalid("states[0].at");
        api.put(ada, "/api/athletes/" + ada + "/activities/" + UUID.randomUUID() + "/points/0", now.points(0, 10)).isInvalid("activityId");
        api.put(ada, "/api/athletes/" + ada + "/activities/nonsense", now.complete()).isInvalid("activityId");
        assertThat(chunks(ada) + activities(ada)).isZero();
    }

    @Test
    void bodiesThatArentWhatTheyShouldBe() {
        var ada = athlete();
        var run = Recording.run(5, 10, hoursAgo(1));
        var points = Api.path(ada, run.id()) + "/points/0";
        api.put(ada, points, "{\"lat\":[1],\"lon\":[\"2\"],\"at\":[1]}").isInvalid("points.lon[0]");
        api.put(ada, points, "{\"lat\":[1e999],\"lon\":[2],\"at\":[1]}").isInvalid("points.lat[0]");
        api.put(ada, points, "{\"lat\":[1],\"lon\":[2],\"at\":[1.5]}").isInvalid("points.at[0]");
        api.put(ada, points, "{\"lat\":[1],\"lon\":[2],\"at\":[99999999999999999999]}").isInvalid("points.at[0]");
        api.put(ada, points, "{\"lat\":[1],\"lon\":[2]}").isInvalid("points");
        api.put(ada, points, "{\"lat\":[1],\"lon\":[2],\"at\":[1],\"seq\":[1]}").isInvalid("points");
        api.put(ada, points, "[]").isInvalid("points");
        api.put(ada, points, "null").isInvalid("body");
        api.put(ada, points, "{\"lat\":[1").isInvalid("body");
        api.put(ada, points, "{\"lat\":[" + "1,".repeat(5_000) + "1],\"lon\":[2],\"at\":[1]}").isInvalid("points.lat");
        api.put(ada, Api.path(ada, run.id()) + "/points/49995", run.points(0, 10)).isInvalid("points");
        api.put(ada, Api.path(ada, run.id()) + "/points/50000", run.points(0, 10)).isInvalid("first");
        api.put(ada, Api.path(ada, run.id()) + "/points/-1", run.points(0, 10)).isInvalid("first");
        api.put(ada, Api.path(ada, run.id()) + "/points/x", run.points(0, 10)).isInvalid("first");

        var complete = Api.path(ada, run.id());
        var states = Recording.states(run.start(), "STARTED", run.end(), "COMPLETE");
        api.put(ada, complete, "{\"type\":\"SWIM\",\"states\":" + states + ",\"points\":0}").isInvalid("type");
        api.put(ada, complete, "{\"type\":0,\"states\":" + states + ",\"points\":0}").isInvalid("type");
        api.put(ada, complete, "{\"states\":" + states + ",\"points\":0}").isInvalid("type");
        api.put(ada, complete, "{\"type\":\"RUN\",\"states\":" + states + "}").isInvalid("points");
        api.put(ada, complete, "{\"type\":\"RUN\",\"states\":" + states + ",\"points\":50001}").isInvalid("points");
        api.put(ada, complete, "{\"type\":\"RUN\",\"states\":" + states + ",\"points\":1.5}").isInvalid("points");
        api.put(ada, complete, "{\"type\":\"RUN\",\"states\":" + states + ",\"points\":0,\"mood\":1}").isInvalid("mood");
        api.put(ada, complete, "{\"type\":\"RUN\",\"states\":[null,null],\"points\":0}").isProblem(400, "invalid-request");
        api.put(ada, complete, "{\"type\":\"RUN\",\"states\":[{\"state\":\"STARTED\",\"at\":1796108400},{}],\"points\":0}").isInvalid("states[0].at");
        assertThat(chunks(ada) + activities(ada)).isZero();
    }

    @Test
    void bodiesThatAreTooLarge() {
        var ada = athlete();
        var run = Recording.run(6, 10, hoursAgo(1));
        var large = "{\"lat\":[" + " ".repeat(2_000_000) + "],\"lon\":[],\"at\":[]}";
        api.put(ada, Api.path(ada, run.id()) + "/points/0", large).isProblem(413, "body-too-large");
        api.publish("PUT", ada, Api.path(ada, run.id()) + "/points/0", BodyPublishers.fromPublisher(BodyPublishers.ofString(large)))
                .isProblem(413, "body-too-large");
        api.put(ada, Api.path(ada, run.id()), " ".repeat(70_000) + run.complete()).isProblem(413, "body-too-large");
        api.put(ada, Api.path(ada, run.id()) + "/points/0", " ".repeat(400_000) + run.points(0, 10)).ok();
    }

    /** A phone with a poor signal: its points take longer to arrive than a request may take once they are here. */
    @Test
    void howLongABodyTakesToArriveDoesntCount() {
        Together.run(2, i -> {
            try {
                slowPhone(i * 50);                                                   // nothing of the body at first, or a part
                return null;
            } catch (IOException | InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private void slowPhone(int atFirst) throws IOException, InterruptedException {
        var ada = athlete();
        var run = Recording.run(16, 10, hoursAgo(1));
        var body = run.points(0, 10);
        try (var phone = new Socket("127.0.0.1", port)) {
            phone.setSoTimeout(20_000);
            var out = phone.getOutputStream();
            out.write(("PUT " + Api.path(ada, run.id()) + "/points/0 HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
                    + "X-Caller-Token: " + Api.GATEWAY + "\r\nX-Athlete-Id: " + ada + "\r\nConnection: close\r\nContent-Length: "
                    + body.length() + "\r\n\r\n" + body.substring(0, atFirst)).getBytes(StandardCharsets.US_ASCII));
            out.flush();
            Thread.sleep(Deadline.REQUEST.plusMillis(500));                          // the slow network itself
            out.write(body.substring(atFirst).getBytes(StandardCharsets.US_ASCII));
            out.flush();
            assertThat(new String(phone.getInputStream().readAllBytes(), StandardCharsets.UTF_8)).startsWith("HTTP/1.1 204");
        }
        assertThat(chunks(ada)).isEqualTo(1);
    }

    /** The longest there may be: 1,000 state changes, 50,000 points, chunks of 5,000. */
    @Test
    void theLimitsThemselvesAreFine() {
        var ada = athlete();
        var ride = Recording.wild(7, 50_000, hoursAgo(10));
        for (int first = 0; first < 50_000; first += 5_000) {
            api.points(ada, ride, first, 5_000).ok();
        }
        var changes = new Object[2_000];
        for (int i = 0; i < 1_000; i++) {
            changes[2 * i] = i == 999 ? ride.end() : ride.start().plusSeconds(i);
            changes[2 * i + 1] = i == 999 ? "COMPLETE" : i % 2 == 0 ? "STARTED" : "PAUSED";
        }
        var saved = api.put(ada, Api.path(ada, ride.id()), Recording.complete("RIDE", 50_000, Recording.states(changes))).ok();
        assertThat(saved.number("distanceMeters")).isPositive();
        assertThat(saved.body().at("/outline/lat")).hasSize(64);
        assertOpens(ada, ride);

        var tooMany = new Object[2_002];
        Arrays.setAll(tooMany, i -> i < 1_998 ? changes[i] : i % 2 == 0 ? ride.end() : i == 2_001 ? "COMPLETE" : "STARTED");
        api.put(ada, Api.path(ada, Recording.id(ride.start())), Recording.complete("RIDE", 0, Recording.states(tooMany))).isInvalid("states");
    }

    /** It was saved, the phone never heard of it, and tries again when its run has become too old to be believed. */
    @Test
    void anOldActivityThatWasSavedStaysSavedForItsPhone() {
        var ada = athlete();
        var run = Recording.run(8, 100, Instant.now().minus(Duration.ofDays(364)));
        api.save(ada, run);
        clock.advance(Duration.ofDays(3));
        api.points(ada, run, 0, 100).ok();
        assertThat(api.complete(ada, run).ok().fact("saved-before")).isNotNull();
        assertThat(api.put(ada, Api.path(ada, run.id()), Recording.complete("RIDE", 7, Recording.states(run.end(), "PAUSED", run.start(), "PAUSED")))
                .ok().text("type")).as("whatever the body says").isEqualTo("RUN");
        assertThat(chunks(ada)).isZero();

        var never = Recording.run(9, 100, Instant.now().minus(Duration.ofDays(364)));
        api.points(ada, never, 0, 100).isInvalid("activityId");
    }

    @Test
    void aDeletedActivityStaysDeleted() {
        var ada = athlete();
        var run = Recording.run(10, 13, hoursAgo(3));
        api.save(ada, run);
        api.delete(ada, Api.path(ada, run.id())).ok();

        api.points(ada, run, 0, 13).ok();
        var again = api.complete(ada, run).ok();
        Contract.fits("put", ACTIVITY, again);
        assertThat(again.text("state")).isEqualTo("DELETED");
        assertThat(chunks(ada)).isZero();
        assertThat(api.get(ada, "/api/feed?of=me").ids()).isEmpty();
        api.activity(ada, ada, run.id()).isProblem(404, "not-found");
    }

    /** The ids are made on the phone, and friends see them: an id alone never decides whose activity is meant. */
    @Test
    void anotherAthletesIdLeadsNowhere() {
        var ada = athlete();
        var eve = athlete(ada, true);
        var adas = Recording.run(11, 61, hoursAgo(5));
        var eves = Recording.run(12, 61, hoursAgo(5)).withId(adas.id());
        api.points(eve, eves, 0, 61).ok();
        api.points(ada, adas, 0, 61).ok();
        api.complete(eve, eves).ok();
        api.complete(ada, adas).ok();
        api.patch(eve, Api.path(eve, adas.id()), "{\"type\":\"RIDE\"}").ok();
        assertOpens(ada, adas);
        assertOpens(eve, eves);
        assertThat(api.activity(ada, ada, adas.id()).text("type")).isEqualTo("RUN");
        api.delete(eve, Api.path(eve, adas.id())).ok();
        assertOpens(ada, adas);
    }

    @Test
    void nobodyWritesUnderAnothersPath() {
        var ada = athlete();
        var ben = athlete();
        api.friends(ada, ben);
        var run = Recording.run(13, 20, hoursAgo(2));
        api.save(ada, run);
        var path = Api.path(ada, run.id());
        api.put(ben, path + "/points/0", "not even json").isProblem(403, "not-yours");
        api.put(ben, path, run.complete()).isProblem(403, "not-yours");
        api.patch(ben, path, "{\"type\":\"RIDE\"}").isProblem(403, "not-yours");
        api.delete(ben, path).isProblem(403, "not-yours");
        api.put("nobody-knows-me", path, run.complete()).isProblem(403, "not-yours");
        api.put(ben, "/api/athletes/" + ada, "{\"name\":\"Ben\",\"country\":\"GB\"}").isProblem(403, "not-yours");
        assertThat(api.activity(ada, ada, run.id()).number("version")).isEqualTo(1);
    }

    /** After a reset the people come back within seconds; a phone must not take its ride for refused meanwhile. */
    @Test
    void somebodyUnknownIsToldSoBeforeAnythingElse() {
        var run = Recording.run(14, 20, hoursAgo(2));
        api.points("not-there-yet", run, 0, 20).isProblem(401, "person-unknown");
        api.put("not-there-yet", Api.path("not-there-yet", run.id()), "{\"type\":\"SWIM\"}").isProblem(401, "person-unknown");
        api.get("not-there-yet", "/api/feed").isProblem(401, "person-unknown");
        api.get(null, "/api/feed").isInvalid("X-Athlete-Id");
    }

    /** A real clock doesn't start on the second, and one that is finer than a millisecond must not cut off the first stretch. */
    @Test
    void theFirstStretchAfterAStartCounts() {
        var ada = athlete();
        var start = hoursAgo(1).plusMillis(508);
        var run = Recording.run(15, 3, start);
        api.points(ada, run, 0, 3).ok();
        var fine = start.toString().replace("Z", "136461Z");
        var saved = api.put(ada, Api.path(ada, run.id()), Recording.complete("RUN", 3, Recording.states(fine, "STARTED", run.end(), "COMPLETE"))).ok();
        assertThat(saved.number("distanceMeters")).isPositive();
        assertThat(saved.text("startedAt")).isEqualTo(start.toString());
        assertThat(saved.number("movingSeconds")).isEqualTo(10);
    }
}
