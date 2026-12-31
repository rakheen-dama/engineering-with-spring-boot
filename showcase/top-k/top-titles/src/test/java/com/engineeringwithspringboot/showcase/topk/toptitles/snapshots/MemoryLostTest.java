package com.engineeringwithspringboot.showcase.topk.toptitles.snapshots;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.App;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Counter;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Redis;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Watcher;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Wire;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Gap 16: after Redis lost its memory everything comes back from the topic. Nobody publishes: loan-counter isn't there. */
@ExtendWith(OutputCaptureExtension.class)
class MemoryLostTest {

    private final Redis redis = Redis.started();
    private final Counter counter = Counter.ready();

    @AfterEach
    void stop() {
        redis.stop();
    }

    @Test
    void killedAndStartedAgain(CapturedOutput output) {
        counter.publish(41);
        counter.publish(42);
        try (var app = new App(counter.and(redis)).awaitReady()) {
            redis.kill();
            await("it is noticed").atMost(Duration.ofSeconds(5)).until(() -> app.api.board("today").status() == 503);
            App.isProblem(app.api.board("today"), 503, "figures-unavailable");
            App.isProblem(app.api.get("/v1/sheets/day/" + Counter.DAY), 503, "figures-unavailable");
            App.isProblem(app.api.get("/v1/titles/hw-0112"), 503, "figures-unavailable");
            assertThat(app.ready()).isFalse();
            assertThat(app.alive()).isTrue();

            redis.start();
            app.awaitReady();
            for (var window : Counter.WINDOWS) {
                assertThat(app.api.board(window).revision()).isEqualTo(42);
            }
            assertThat(app.api.get("/v1/sheets").revision()).isEqualTo(42);
            assertThat(app.api.get("/v1/sheets/day/" + Counter.DAY).revision()).isEqualTo(42);
            assertThat(app.api.get("/api/counting").revision()).isEqualTo(42);
            assertThat(output.getAll().split("Redis isn't answering", -1)).as("one line when it goes").hasSizeLessThanOrEqualTo(3);
            assertThat(output.getAll().split("Redis is back", -1)).as("one when it is back").hasSizeLessThanOrEqualTo(3);
            assertThat(output.getAll()).doesNotContain(Redis.PASSWORD, App.TOKEN);
        }
    }

    /** The connection never broke, so only the missing marker tells. */
    @Test
    void emptiedWithoutAWord() {
        counter.publish(7);
        try (var app = new App(counter.and(redis)).awaitReady()) {
            redis.commands().flushall();
            await("within seconds").atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(20)).until(app::ready);
            app.awaitRevision("ever", 7);
        }
    }

    /** Right before the fill is marked whole, everything that it has written is gone. */
    @Test
    void lostDuringAFill(CapturedOutput output) throws Exception {
        counter.publish(7);
        try (var wire = new Wire(redis.port())) {
            wire.before("KEYS[2] the marker", () -> redis.commands().flushall());
            try (var app = new App(counter.and(wire.port())).awaitReady()) {
                assertThat(wire.happened()).isTrue();
                assertThat(output.getAll()).contains("lost its memory while the snapshots were copied");
                for (var window : Counter.WINDOWS) {
                    assertThat(app.api.board(window).revision()).isEqualTo(7);
                }
            }
        }
    }

    /** Redis says yes to the last step, and the answer is lost. */
    @Test
    void theLastAnswerIsLost() throws Exception {
        counter.publish(7);
        try (var wire = new Wire(redis.port())) {
            wire.before("KEYS[2] the marker", wire::loseAnswers);
            try (var app = new App(counter.and(wire.port())).awaitReady()) {
                assertThat(wire.happened()).isTrue();
                assertThat(app.api.board("today").revision()).isEqualTo(7);
            }
        }
    }

    /** Two instances, publications going on, Redis emptied again and again: what comes back is never older than what was there. */
    @Test
    void neverOlderThanBeforeTheLoss() throws Exception {
        counter.publish(1);
        try (var one = new App(counter.and(redis)).awaitReady(); var two = new App(counter.and(redis)).awaitReady()) {
            var onThePage = Watcher.of("today", one.api, two.api);
            long revision = 1;
            for (int loss = 0; loss < 5; loss++) {
                for (int i = 0; i < 10; i++) {
                    counter.publish(++revision);
                }
                one.awaitRevision("today", revision);
                redis.commands().flushall();
                one.awaitReady();
                one.awaitRevision("today", revision);
            }
            onThePage.neverWentBack();
        }
    }
}
