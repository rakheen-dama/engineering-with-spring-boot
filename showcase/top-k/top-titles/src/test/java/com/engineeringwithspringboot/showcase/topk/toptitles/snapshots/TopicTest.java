package com.engineeringwithspringboot.showcase.topk.toptitles.snapshots;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.App;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Counter;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Kafka;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Redis;
import java.time.Duration;
import java.util.List;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** What can be on the topic, and what can't be there yet. */
@ExtendWith(OutputCaptureExtension.class)
class TopicTest {

    private final Redis redis = Redis.started();
    private final Counter counter = new Counter(Kafka.shared());

    @AfterEach
    void stop() {
        redis.stop();
    }

    /** No topic, an empty one, one without a board: never marked as whole, or "ready" would mean nothing. */
    @Test
    void beforeTheFirstFigures(CapturedOutput output) {
        try (var app = new App(counter.and(redis))) {
            await().atMost(Duration.ofSeconds(20)).until(() -> output.getAll().contains("The topic holds no figures yet"));
            assertThat(app.ready()).isFalse();
            App.isProblem(app.api.board("today"), 503, "figures-unavailable");

            Kafka.shared().declare(counter.topic);
            counter.send(List.of(counter.record("sheets", 1, Counter.list(1, 1))));
            await("some looks").during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(4)).until(() -> !app.ready());
            assertThat(redis.commands().keys("*")).isEmpty();

            counter.publish(2);
            app.awaitReady();
            assertThat(app.api.board("today").revision()).isEqualTo(2);
            assertThat(output.getAll().split("The topic holds no figures yet", -1)).as("said once").hasSize(2);
        }
    }

    @Test
    void aSheetLeavesTheList() {
        var sheet = "sheet:day:" + Counter.DAY;
        Kafka.shared().declare(counter.topic);
        counter.publish(1);
        try (var app = new App(counter.and(redis)).awaitReady()) {
            assertThat(app.api.get("/v1/sheets/day/" + Counter.DAY).status()).isEqualTo(200);
            var list = Counter.list(2, 2);
            list.putArray("sheets");
            counter.send(List.of(counter.record("sheets", 2, list), counter.record(sheet, 2, null)));
            await().atMost(Duration.ofSeconds(10)).until(() -> redis.commands().exists("top:" + sheet) == 0);
            App.isProblem(app.api.get("/v1/sheets/day/" + Counter.DAY), 404, "not-found");
            assertThat(app.api.get("/v1/sheets").body().required("sheets")).isEmpty();

            redis.commands().flushall();
            app.awaitReady();
            assertThat(redis.commands().exists("top:" + sheet)).as("a fill knows the tombstone too").isZero();
        }
    }

    /** They stop nothing, blank nothing, and nothing of them is in the log. */
    @Test
    void recordsThatNobodyCanRead(CapturedOutput output) {
        Kafka.shared().declare(counter.topic);
        counter.publish(1);
        try (var app = new App(counter.and(redis)).awaitReady()) {
            var good = Counter.board("today", 9).toString();
            var noTitles = Counter.board("today", 9);
            noTitles.remove("titles");
            counter.send(List.of(
                    counter.record("board:today", "9", "Secret, no JSON"),
                    counter.record("board:today", "9", "null"),
                    counter.record("board:today", "9", noTitles.toString()),
                    counter.record("board:today", "Secret", good),
                    counter.record("board:today", "10", good),
                    new ProducerRecord<>(counter.topic, "board:today", good),
                    counter.record("something:new", "9", good),
                    counter.record("board:ever", 9, Counter.board("ever", 9).put("addedLater", true))));
            app.awaitRevision("ever", 9);
            assertThat(app.api.board("today").revision()).as("the last good figures").isEqualTo(1);
            assertThat(redis.commands().keys("*new*")).isEmpty();
            counter.publish(11);
            app.awaitRevision("today", 11);
            assertThat(output.getAll().split("can't be read and is passed over", -1)).as("said once a minute").hasSize(2);
            assertThat(output.getAll()).doesNotContain("Secret");
        }
    }

    /** Deleted and made again: the old position means nothing in it. */
    @Test
    void aTopicMadeAnew() {
        Kafka.shared().declare(counter.topic);
        for (int revision = 1; revision <= 5; revision++) {
            counter.publish(revision);
        }
        try (var app = new App(counter.and(redis)).awaitReady()) {
            Kafka.shared().delete(counter.topic);
            Kafka.shared().declare(counter.topic);
            counter.publish(6);
            app.awaitRevision("ever", 6);
        }
    }
}
