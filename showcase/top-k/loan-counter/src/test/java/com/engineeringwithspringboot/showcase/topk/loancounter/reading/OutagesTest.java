package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loancounter.support.App;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Burst;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Counter;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Desks;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Kafka;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Watch;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** What counting needs goes away and comes back, and nobody touches the service. */
class OutagesTest {

    private static void awaitReadiness(App app, int status) {
        await("readiness " + status).atMost(Duration.ofSeconds(40)).pollInterval(Duration.ofMillis(100))
                .until(() -> app.manage("/actuator/health/readiness").statusCode() == status);
    }

    /** The lesson's episode 5, with one shard and then with all. Longer than it waits for a connection. */
    @Test
    void aShardThenAll() throws Exception {
        var counter = new Counter(Kafka.shared());
        try (var app = counter.app(); var burst = new Burst(counter, 20); var watch = new Watch(counter)) {
            awaitReadiness(app, 200);
            counter.awaitCounted();
            for (var away : new int[][] {{2}, {0, 1, 2, 3}}) {
                for (int shard : away) {
                    counter.open(shard, false);
                }
                try {
                    awaitReadiness(app, 503);
                    TimeUnit.SECONDS.sleep(4);
                } finally {
                    for (int shard : away) {
                        counter.open(shard, true);
                    }
                }
                counter.awaitCounted();
                awaitReadiness(app, 200);
            }
            var desks = burst.end();
            counter.assertExact(desks);
            assertThat(watch.wrongs(desks)).isEmpty();
        }
    }

    /** Gaps 3 and 4: it starts without Kafka, isn't ready, and counts once Kafka is there; also after a kill. */
    @Test
    void kafkaComesLateAndIsKilled() {
        var kafka = new Kafka();
        var counter = new Counter(kafka);
        try (var app = counter.app(); var desks = new Desks(kafka, counter.topic)) {
            assertThat(app.manage("/actuator/health/readiness").statusCode()).isEqualTo(503);
            assertThat(app.manage("/actuator/health/liveness").statusCode()).isEqualTo(200);
            kafka.start();
            counter.awaitCounted();
            awaitReadiness(app, 200);
            desks.handIn("a", "b", "c", "d", "e", "f", "g");
            counter.assertExact(desks);

            desks.handIn("a", "b", "c", "d", "e", "f", "g");
            kafka.kill();
            awaitReadiness(app, 503);
            kafka.again();
            counter.awaitCounted();
            awaitReadiness(app, 200);
            try (var after = new Desks(kafka, counter.topic)) {
                after.handIn("a");
                counter.awaitCounted();
            }
            assertThat(counter.ever()).isEqualTo(Map.of("a", 3L, "b", 2L, "c", 2L, "d", 2L, "e", 2L, "f", 2L, "g", 2L));
        } finally {
            kafka.close();
        }
    }

    /** Kafka's name can't be looked up at the start: the thread doesn't end with that. */
    @Test
    void aNameThatNobodyKnows() throws Exception {
        var counter = new Counter(Kafka.shared());
        try (var app = counter.app("KAFKA_BOOTSTRAP_SERVERS=no-such-host.invalid:9092")) {
            TimeUnit.SECONDS.sleep(3);
            assertThat(app.context.getBean(Reader.class).isRunning()).isTrue();
            assertThat(app.context.getBean(Reader.class).complaints()).isEmpty();
            assertThat(app.manage("/actuator/health/readiness").statusCode()).isEqualTo(503);
        }
    }

    /** An Error can end the thread of Kafka's admin client, which then answers nothing any more; closed is the same to who asks. */
    @Test
    void anAdminClientThatHasEnded() {
        var counter = new Counter(Kafka.shared());
        try (var app = counter.app(); var desks = new Desks(counter.kafka, counter.topic)) {
            counter.awaitCounted();
            app.context.getBean(LoansTopic.class).admin().close(Duration.ZERO);
            desks.handIn("a", "b", "c", "d", "e", "f", "g");
            counter.assertExact(desks);
            awaitReadiness(app, 200);
        }
    }

    /** And without its databases. */
    @Test
    void shardsThatComeLate() {
        var counter = new Counter(Kafka.shared());
        counter.open(3, false);
        try (var app = counter.app(); var desks = new Desks(counter.kafka, counter.topic)) {
            assertThat(app.manage("/actuator/health/readiness").statusCode()).isEqualTo(503);
            await().atMost(Duration.ofSeconds(20)).ignoreExceptions().until(() -> desks.handIn("a", "b", "c", "d", "e", "f", "g") != null);
            counter.open(3, true);
            counter.assertExact(desks);
            awaitReadiness(app, 200);
        }
    }
}
