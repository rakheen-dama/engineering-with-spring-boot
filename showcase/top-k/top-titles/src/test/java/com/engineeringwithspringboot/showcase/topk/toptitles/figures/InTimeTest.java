package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.App;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Counter;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Redis;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Together;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Wire;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** The gateway gives up after 2 s and answers 504. Whatever a request waits for here, it has our own answer before that. */
class InTimeTest {

    /** Redis takes nearly as long as it may, twice for each page, and there are more pages than places. */
    @Test
    void titlesThatWaitForAPlaceAndThenForRedis() throws Exception {
        var redis = Redis.started();
        var counter = Counter.ready();
        counter.send(List.of(counter.record("sheet:day:2026-12-22", 1, Counter.sheet(1).put("id", "2026-12-22"))));       // the list names it too
        counter.publish(1);
        try (var wire = new Wire(redis.port()); var app = new App(counter.and(wire.port())).awaitReady()) {
            assertThat(app.api.get("/v1/titles/hw-0112").status()).isEqualTo(200);
            wire.delayAnswers(Duration.ofMillis(450));
            var answers = Together.run(100, i -> {
                pause(i < 40 ? i * 4 : 900 + (i - 40) * 10);                  // so that some wait for nearly as long as they may
                long began = System.nanoTime();
                var answer = app.api.get("/v1/titles/hw-0112");
                long took = (System.nanoTime() - began) / 1_000_000;
                return new Answer(answer.status() == 200 ? "200" : answer.code(), took);
            });
            var slowest = answers.stream().mapToLong(Answer::millis).max().orElseThrow();
            var said = answers.stream().collect(Collectors.groupingBy(Answer::said, Collectors.counting()));
            System.out.println(said + ", slowest " + slowest + " ms");
            assertThat(said.keySet()).as("Redis is slow, not gone").contains("200", "busy");
            assertThat(slowest).isLessThan(1_800);
        } finally {
            redis.stop();
        }
    }

    private record Answer(String said, long millis) {
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
