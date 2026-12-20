package com.engineeringwithspringboot.showcase.strava.companions.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.companions.CompanionsProperties;
import com.engineeringwithspringboot.showcase.strava.companions.people.Course;
import com.engineeringwithspringboot.showcase.strava.companions.recording.ActivityIds;
import com.engineeringwithspringboot.showcase.strava.companions.recording.Point;
import com.engineeringwithspringboot.showcase.strava.companions.recording.Recording;
import com.engineeringwithspringboot.showcase.strava.companions.recording.StateChange.State;
import com.engineeringwithspringboot.showcase.strava.companions.recording.Type;
import com.engineeringwithspringboot.showcase.strava.companions.saving.Fellmark;
import com.engineeringwithspringboot.showcase.strava.companions.saving.FellmarkForTests;
import com.engineeringwithspringboot.showcase.strava.companions.support.PublicApi;
import com.engineeringwithspringboot.showcase.strava.companions.support.PublicApi.Reply;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;

/** contracts/live.md, "What a phone sends". */
class LiveSenderTest {

    private static final Instant START = Instant.now().minusSeconds(600);
    private static final Duration HOUR = Duration.ofHours(1);

    private final PublicApi api = new PublicApi();
    private final Recording run = new Recording(ActivityIds.newAt(START.toEpochMilli()), "dunja", Type.RUN, true, START);
    private final List<Point> way = new Course("GB", Type.RUN, 1).points(START, Duration.ofMinutes(20));     // 241 points
    private LiveSender sender;

    @AfterEach
    void close() {
        if (sender != null) {
            sender.close();
        }
        api.close();
    }

    @Test
    void theStartEachPointAndTheEndAreToldAtOnce() {
        start(HOUR);
        assertThat(update(0).get("state").asString()).isEqualTo("RECORDING");
        assertThat(seq(update(0))).isEmpty();
        take(0, 1);
        assertThat(seq(update(1))).containsExactly(0);
        take(1, 2);
        var second = update(2);
        assertThat(seq(second)).containsExactly(1);
        assertThat(second.at("/points/at/0").asLong()).isEqualTo(way.get(1).at());
        assertThat(second.get("distanceMeters").asInt()).isEqualTo(run.distanceMeters()).isPositive();

        run.press(State.COMPLETE, START.plusSeconds(6));
        sender.changed();

        assertThat(update(3).get("state").asString()).isEqualTo("FINISHED");
        assertThat(update(3).get("movingSeconds").asInt()).isEqualTo(6);
        sender.makeSureTheEndIsKnown();
        assertThat(updates()).as("known already").hasSize(4);
        assertThat(api.requests).allSatisfy(request -> {
            assertThat(request.who()).isEqualTo("dunja");
            assertThat(request.path()).isEqualTo("/api/athletes/dunja/live");
        });
    }

    /** So that friends see the difference between somebody who stands still and somebody without a signal. */
    @Test
    void anUpdateWithoutPointsGoesOutWhenNothingHappens() {
        start(Duration.ofMillis(50));
        assertThat(seq(update(3))).isEmpty();
    }

    @Test
    void whatAHoleInTheNetworkSwallowedComesWithTheFirstUpdateAfterIt() {
        start(HOUR);
        update(0);
        api.instead = request -> Reply.NONE;
        for (int i = 0; i < 3; i++) {
            take(i, i + 1);
            update(i + 1);
        }
        api.instead = request -> null;
        take(3, 4);

        assertThat(seq(update(4))).containsExactly(0, 1, 2, 3);
        take(4, 5);
        assertThat(seq(update(5))).containsExactly(4);
    }

    @Test
    void theNewestHundredAtMost() {
        take(0, 241);
        start(HOUR);
        assertThat(seq(update(0))).isEqualTo(IntStream.range(141, 241).boxed().toList());
    }

    /** While one is on its way the next waits, and then goes with the newest figures only. */
    @Test
    void oneAtATime() throws Exception {
        var arrived = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var atOnce = new AtomicInteger();
        var most = new AtomicInteger();
        api.instead = request -> {
            most.accumulateAndGet(atOnce.incrementAndGet(), Math::max);
            arrived.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            atOnce.decrementAndGet();
            return null;
        };
        try {
            start(HOUR);
            assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();
            for (int i = 0; i < 20; i++) {
                take(i, i + 1);
            }
            assertThat(updates()).hasSize(1);
        } finally {
            release.countDown();
        }
        assertThat(seq(update(1))).hasSize(20);
        assertThat(most).hasValue(1);
    }

    @Test
    void anEndThatWasLostIsToldOnceMoreWhenAsked() {
        start(HOUR);
        update(0);
        take(0, 3);
        api.instead = request -> request.body().get("state").asString().equals("FINISHED") ? Reply.problem(502, "upstream-unavailable") : null;
        run.press(State.COMPLETE, START.plusSeconds(20));
        sender.changed();
        await().until(() -> updates().getLast().get("state").asString().equals("FINISHED"));
        int before = updates().size();
        api.instead = request -> null;

        sender.makeSureTheEndIsKnown();

        assertThat(updates()).hasSize(before + 1);
        sender.makeSureTheEndIsKnown();
        assertThat(updates()).hasSize(before + 1);
    }

    /** An end from yesterday, found in a journal: its session is long over, and friends would see somebody come home now. */
    @ParameterizedTest
    @CsvSource({"59, 1", "61, 0"})
    void anEndIsToldForAnHour(int minutesAgo, int updates) {
        var end = Instant.now().minus(Duration.ofMinutes(minutesAgo));
        var old = new Recording(ActivityIds.newAt(end.toEpochMilli() - 600_000), "dunja", Type.RUN, true, end.minusSeconds(600));
        old.press(State.COMPLETE, end);

        new LiveSender(fellmark(HOUR), old, HOUR).makeSureTheEndIsKnown();

        assertThat(updates()).hasSize(updates);
    }

    private void start(Duration every) {
        sender = new LiveSender(fellmark(every), run, every).start();
    }

    private Fellmark fellmark(Duration every) {
        return FellmarkForTests.at(new CompanionsProperties(api.uri(), Path.of("."), HOUR, 1000, Duration.ofSeconds(10), 4,
                Duration.ofMillis(1), HOUR, Duration.ofSeconds(10), every, 10));
    }

    private void take(int from, int to) {
        way.subList(from, to).forEach(run::take);
        if (sender != null) {
            sender.changed();
        }
    }

    private JsonNode update(int i) {
        return await().until(() -> updates().size() > i ? updates().get(i) : null, update -> update != null);
    }

    private List<JsonNode> updates() {
        return api.requests("POST", ".*/live").stream().map(PublicApi.Request::body).toList();
    }

    private static List<Integer> seq(JsonNode update) {
        return update.at("/points/seq").valueStream().map(JsonNode::asInt).toList();
    }
}
