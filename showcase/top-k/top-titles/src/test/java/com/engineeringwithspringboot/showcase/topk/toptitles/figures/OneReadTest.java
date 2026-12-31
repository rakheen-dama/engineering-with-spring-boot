package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.App;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Counter;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Redis;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Together;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Ported from the lesson (PrecomputedReadsTest): however many ask, nothing is computed. Redis itself says what it was asked. */
class OneReadTest {

    private static final Redis REDIS = Redis.started();
    private App app;

    @BeforeEach
    void start() {
        REDIS.commands().flushall();
        var counter = Counter.ready();
        counter.publish(5);
        app = new App(counter.and(REDIS)).awaitReady();
    }

    @AfterEach
    void stop() {
        app.close();
    }

    @AfterAll
    static void stopRedis() {
        REDIS.stop();
    }

    @Test
    void aHundredReadersAtOnceAreAHundredReads() {
        assertThat(reads(() -> {
            var answers = Together.run(100, _ -> app.api.board("today"));
            assertThat(answers).allSatisfy(answer -> assertThat(answer.revision()).isEqualTo(5));
        })).isEqualTo(100);
        assertThat(reads(() -> app.api.get("/v1/sheets"))).isEqualTo(1);
        assertThat(reads(() -> app.api.get("/v1/sheets/day/" + Counter.DAY))).isEqualTo(2);
        assertThat(reads(() -> app.api.get("/api/counting"))).isEqualTo(1);
    }

    private static long reads(Runnable asking) {
        REDIS.commands().configResetstat();
        asking.run();
        var stats = REDIS.commands().info("commandstats");
        assertThat(stats).as("nothing is written, and no script runs").doesNotContain("cmdstat_eval", "cmdstat_hset");
        var calls = Pattern.compile("cmdstat_hget:calls=(\\d+)").matcher(stats);
        return calls.find() ? Long.parseLong(calls.group(1)) : 0;
    }
}
