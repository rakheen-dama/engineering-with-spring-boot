package com.engineeringwithspringboot.showcase.topk.toptitles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.App;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Counter;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Kafka;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Redis;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Together;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Whatever is away: it starts, says so honestly, never stands still, and goes on by itself. With a Kafka of its own. */
@ExtendWith(OutputCaptureExtension.class)
class OutageTest {

    @Test
    void kafkaAndRedisComeAndGo(CapturedOutput output) {
        var redis = Redis.notStarted();
        var kafka = Kafka.notStarted();
        var counter = new Counter(kafka);
        try (var app = new App(counter.and(redis))) {
            assertThat(app.alive()).isTrue();
            assertThat(app.ready()).isFalse();
            App.isProblem(app.api.board("today"), 503, "figures-unavailable");

            kafka.start();
            kafka.declare(counter.topic);
            counter.publish(1);
            assertThat(app.ready()).as("without Redis").isFalse();
            redis.start();
            app.awaitReady();
            assertThat(app.api.board("today").revision()).isEqualTo(1);

            kafka.kill();
            await("Kafka is missed").atMost(Duration.ofSeconds(20)).until(() -> output.getAll().contains("Kafka isn't answering"));
            assertThat(app.ready()).as("old figures are served, also without Kafka").isTrue();
            assertThat(app.api.board("today").revision()).isEqualTo(1);

            redis.kill();
            redis.start();
            await().atMost(Duration.ofSeconds(10)).until(() -> output.getAll().split("Redis is back", -1).length == 3);
            assertThat(app.ready()).as("Redis is empty, and nobody can fill it").isFalse();
            App.isProblem(app.api.board("today"), 503, "figures-unavailable");

            kafka.startAgain();
            await("back").atMost(Duration.ofSeconds(60)).until(app::ready);
            assertThat(app.api.board("today").revision()).isEqualTo(1);
            counter.publish(2);
            app.awaitRevision("ever", 2);
            assertThat(output.getAll().split("Redis isn't answering", -1)).as("at the start, and when it was killed").hasSize(3);
            assertThat(output.getAll().split("Kafka isn't answering", -1)).as("once each time").hasSizeLessThanOrEqualTo(3);
            assertThat(output.getAll().split("Kafka is back", -1)).hasSizeLessThanOrEqualTo(3);
            assertThat(output.getAll()).contains("Kafka is back").doesNotContain("again in a second", Redis.PASSWORD, App.TOKEN);
        } finally {
            redis.stop();
            kafka.stop();
        }
    }

    /** It stands still with every connection open: 500 ms, and nobody waits for the others. */
    @Test
    void redisIsFrozen() {
        var redis = Redis.started();
        var counter = Counter.ready();
        counter.publish(1);
        try (var app = new App(counter.and(redis)).awaitReady()) {
            redis.pause();
            try {
                var answers = Together.run(50, _ -> {
                    long began = System.nanoTime();
                    App.isProblem(app.api.board("today"), 503, "figures-unavailable");
                    return Duration.ofNanos(System.nanoTime() - began);
                });
                assertThat(answers).allSatisfy(took -> assertThat(took).isLessThan(Duration.ofSeconds(2)));
                assertThat(app.ready()).isFalse();
            } finally {
                redis.goOn();
            }
            app.awaitReady();
            assertThat(app.api.board("today").revision()).isEqualTo(1);
        } finally {
            redis.stop();
        }
    }
}
