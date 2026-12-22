package com.engineeringwithspringboot.showcase.strava.live.friends;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.live.support.LiveTest;
import com.engineeringwithspringboot.showcase.strava.live.support.Redis;
import com.engineeringwithspringboot.showcase.strava.live.support.Together;
import com.engineeringwithspringboot.showcase.strava.live.support.Wire;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Redis loses its memory, at the worst moments. Until the copy is whole nobody is told "not out", and nobody withdrawn gets in. */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class CopyAfterLossTest extends LiveTest {

    private static final Redis REDIS = Redis.notStarted();
    private static Wire wire;

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        REDIS.start();
        wire = new Wire(REDIS.port());
        registry.add("live.redis.port", wire::port);
        ownTopic(registry);
    }

    @AfterAll
    static void stop() throws IOException {
        wire.close();
        REDIS.stop();
    }

    private final String fay = somebody("fay");
    private final String gus = somebody("gus");
    private final String hal = somebody("hal");

    @Override
    protected Redis redis() {
        return REDIS;
    }

    /** Gus is Fay's friend. Hal was, and the topic still has the event that made them friends. */
    @BeforeEach
    void friendsAndOneWithdrawn() {
        awaitCopied();
        friends(fay, gus);
        friends(fay, hal);
        says(fay, hal, false);
        awaitApplied();
    }

    @Test
    void killedAndStartedAgainEmptyWhileEventsArrive(CapturedOutput output) {
        var ida = somebody("ida");
        var jon = somebody("jon");
        friends(fay, ida);
        awaitApplied();
        REDIS.kill();
        var started = new AtomicBoolean();
        var events = Together.start(1, _ -> {
            says(fay, ida, false);                                          // while Redis is away: the listener has to wait
            await().atMost(Duration.ofSeconds(60)).until(started::get);
            friends(fay, jon);
            return null;
        });
        await("it is noticed").atMost(Duration.ofSeconds(10)).until(() -> poll(gus, fay, null).code().equals("live-unavailable"));
        isProblem(api.get(gus, "/api/live"), 503, "live-unavailable");
        assertThat(ready()).isFalse();

        REDIS.start();
        started.set(true);
        var ride = newActivity();
        await("following again").atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(20)).until(() -> {
            share(fay, update(ride, "RECORDING", 0, 0, 1));
            for (var turnedAway : new String[] {hal, ida}) {
                assertThat(poll(turnedAway, fay, null).status()).as("somebody who was turned away").isNotEqualTo(200);
            }
            var answer = poll(gus, fay, null);
            assertThat(answer.code()).as("a friend is told that it is being rebuilt, never that Fay isn't out")
                    .isIn("live-unavailable", "being-rebuilt", null);
            return answer.status() == 200;
        });
        isProblem(poll(hal, fay, null), 404, "not-live");
        isProblem(poll(ida, fay, null), 404, "not-live");
        Together.results(events);
        awaitApplied();
        assertThat(poll(jon, fay, null).status()).isEqualTo(200);
        assertThat(output.getAll().split("Redis isn't answering", -1)).as("one line when it goes").hasSize(2);
        assertThat(output.getAll().split("Redis is back", -1)).as("one when it is back").hasSize(2);
        assertThat(output.getAll()).doesNotContain(Redis.PASSWORD);
    }

    /** Right before the copy is marked whole, everything that was written is gone. */
    @Test
    void lostBetweenTheCopyAndItsMark(CapturedOutput output) {
        wire.before("'given-up'", () -> REDIS.commands().flushall());
        REDIS.commands().flushall();
        await().atMost(Duration.ofSeconds(20)).until(wire::happened);
        share(fay, update(newActivity(), "RECORDING", 0, 0, 1));
        await("following again").atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(10)).until(() -> {
            var answer = poll(gus, fay, null);
            assertThat(answer.code()).as("an empty copy isn't served").isIn("being-rebuilt", null);
            return answer.status() == 200;
        });
        isProblem(poll(hal, fay, null), 404, "not-live");
        assertThat(output.getAll()).contains("Redis lost its memory while the friendships were copied: again");
    }

    /** Somebody else is copying: this one waits. A token of one's own, left over by an answer that got lost, is no obstacle. */
    @Test
    void whoeverElseIsCopying() {
        REDIS.commands().flushall();
        REDIS.commands().set("live:friends-copying", "somebody else");
        for (int look = 0; look < 3; look++) {                              // the third begins after the second was answered
            wire.before("{'busy'}", () -> { });
            await("a look").atMost(Duration.ofSeconds(20)).until(wire::happened);
        }
        assertThat(REDIS.commands().get("live:friends-copying")).isEqualTo("somebody else");
        assertThat(REDIS.commands().exists("live:friends-copied")).isZero();
        isProblem(poll(gus, fay, null), 503, "being-rebuilt");
        REDIS.commands().del("live:friends-copying");
        awaitCopied();
    }

    /** The answer to "may I copy?" is lost, after Redis has said yes. The token must not keep us out for a minute. */
    @Test
    void theAnswerToTheFirstStepIsLost() {
        wire.before("{'busy'}", wire::loseAnswers);
        REDIS.commands().flushall();
        await().atMost(Duration.ofSeconds(20)).until(wire::happened);
        await("the copy goes on without the first answer").atMost(Duration.ofSeconds(20)).ignoreExceptions()
                .until(() -> ready() && REDIS.commands().exists("live:friends-copied") == 1);
        share(fay, update(newActivity(), "RECORDING", 0, 0, 1));
        assertThat(poll(gus, fay, null).status()).isEqualTo(200);
    }

    /** It stands still, with every connection open: nobody waits long for it, and it goes on where it was. */
    @Test
    void standingStill() {
        share(fay, update(newActivity(), "RECORDING", 0, 0, 1));
        REDIS.pause();
        try {
            isProblem(poll(gus, fay, null), 503, "live-unavailable");
            isProblem(share(fay, update(newActivity(), "RECORDING", 0, 0, 1)), 503, "live-unavailable");
            assertThat(ready()).isFalse();
        } finally {
            REDIS.goOn();
        }
        await().atMost(Duration.ofSeconds(20)).until(() -> poll(gus, fay, null).status() == 200);
    }

    /** An event that nobody can read doesn't stop those behind it, nor the copy. */
    @Test
    void unreadableEvents(CapturedOutput output) {
        kafka().send(topic, "x", "{\"athleteId\":\"Secret Name\"}");
        kafka().send(topic, "y", "no json");
        kafka().send(topic, "z", "{\"athleteId\":\"" + fay + "\",\"friendId\":\"" + gus + "\",\"accepted\":false,\"version\":0}");
        var ida = somebody("ida");
        friends(fay, ida);
        awaitApplied();
        REDIS.commands().flushall();
        awaitCopied();
        share(fay, update(newActivity(), "RECORDING", 0, 0, 1));
        assertThat(poll(ida, fay, null).status()).isEqualTo(200);
        assertThat(poll(gus, fay, null).status()).isEqualTo(200);
        assertThat(output.getAll()).contains("can't be read and is skipped").doesNotContain("Secret Name", "no json");
    }
}
