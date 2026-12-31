package com.engineeringwithspringboot.showcase.topk.toptitles.snapshots;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.App;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Counter;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Redis;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Watcher;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Wire;
import java.time.Duration;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Gap 5: an older revision never replaces a newer one, whoever writes it and however late. */
@ExtendWith(OutputCaptureExtension.class)
class NeverOlderTest {

    private static final String KEY = "board:today";

    private final Redis redis = Redis.started();
    private final Counter counter = Counter.ready();

    @AfterEach
    void stop() {
        redis.stop();
    }

    /** Kafka never compacts the file it is writing: a new instance reads hours of old snapshots, over the newest that all share. */
    @Test
    void anInstanceThatStartsReplaysTheTopicAndNobodySeesIt(CapturedOutput output) throws Exception {
        counter.send(LongStream.rangeClosed(1, 150).boxed().flatMap(r -> counter.publication(r).stream()).toList());
        try (var first = new App(counter.and(redis)).awaitReady()) {
            assertThat(first.api.board("today").revision()).as("the first thing anybody sees").isEqualTo(150);
            var inRedis = Watcher.of(redis, KEY);
            var onThePage = Watcher.of("today", first.api);
            try (var _ = new App(counter.and(redis))) {
                awaitCopies(output, 2);                                       // it is ready before that: Redis is full
            }
            inRedis.neverWentBack();
            onThePage.neverWentBack();
        }
    }

    /** One instance's writing is stuck on its way to Redis while the other one goes on. It arrives, and is too late. */
    @Test
    void whatWasWrittenLate(CapturedOutput output) throws Exception {
        counter.publish(10);
        try (var wire = new Wire(redis.port()); var slow = new App(counter.and(wire.port())).awaitReady();
             var quick = new App(counter.and(redis)).awaitReady()) {
            awaitCopies(output, 2);
            var inRedis = Watcher.of(redis, "board:last-60-minutes");
            wire.before("top:board:last-60-minutes", () -> {
                counter.publish(12);
                quick.awaitRevision("ever", 12);
                await("the slow one gives up").atMost(Duration.ofSeconds(10)).until(() -> output.getAll().contains("Redis isn't answering"));
            });
            counter.publish(11);
            await().atMost(Duration.ofSeconds(20)).until(wire::happened);
            awaitCopies(output, 3);                                           // its writing failed, so the slow one has begun again
            inRedis.neverWentBack();
            assertThat(slow.api.board("last-60-minutes").revision()).isEqualTo(12);
        }
    }

    /** So many times in all has an instance finished copying the whole topic. */
    private static void awaitCopies(CapturedOutput output, int times) {
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(20))
                .until(() -> output.getAll().split("snapshots of the topic, up to revision", -1).length > times);
    }

    /** Two instances copy the same publications at full speed, and one of them is started again and again. */
    @Test
    void twoInstances(CapturedOutput output) throws Exception {
        counter.publish(1);
        try (var one = new App(counter.and(redis)).awaitReady(); var two = new App(counter.and(redis)).awaitReady()) {
            var inRedis = Watcher.of(redis, KEY);
            var onThePage = Watcher.of("today", one.api, two.api);
            long revision = 1;
            for (int restart = 0; restart < 3; restart++) {
                try (var _ = new App(counter.and(redis))) {
                    for (int i = 0; i < 40; i++) {
                        counter.publish(++revision);
                    }
                    awaitCopies(output, 3 + restart);
                }
            }
            one.awaitRevision("ever", revision);
            two.awaitRevision("ever", revision);
            inRedis.neverWentBack();
            onThePage.neverWentBack();
        }
    }
}
