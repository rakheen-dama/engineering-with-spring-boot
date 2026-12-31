package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loancounter.support.Burst;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Counter;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Desks;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Instance;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Kafka;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Watch;
import java.time.Duration;
import java.time.Instant;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Processes that are killed, frozen and stopped in the middle of a burst (gap 9; the lesson's episode 5). Kafka gives the
 * partitions of one that is silent to somebody else after 2 s here, not 10.
 */
class KilledTest {

    private static final String[] IMPATIENT = {"spring.kafka.consumer.properties.session.timeout.ms=2000",
            "spring.kafka.consumer.properties.heartbeat.interval.ms=500"};

    /** SIGKILL at any moment: what was only in memory is read again, what was written isn't. */
    @Test
    void killedAgainAndAgain() throws Exception {
        var counter = new Counter(Kafka.shared());
        var random = new Random(7);
        var instance = new Instance(counter.settings(IMPATIENT));
        try (var burst = new Burst(counter, 10); var watch = new Watch(counter)) {
            for (int kill = 0; kill < 5; kill++) {
                long before = counted(counter);
                var started = Instant.now();
                await("it counts").atMost(Duration.ofSeconds(60)).until(() -> counted(counter) > before);
                if (kill % 2 == 0) {                                      // the others may die before they have set a mark
                    await("all its marks").atMost(Duration.ofSeconds(60)).ignoreExceptions().until(() -> counter.countedUpTo().isAfter(started));
                }
                TimeUnit.MILLISECONDS.sleep(random.nextInt(1_500));       // anywhere between two flushes, or in one
                instance.kill();
                instance = new Instance(counter.settings(IMPATIENT));
            }
            var desks = burst.end();
            counter.assertExact(desks);
            assertThat(watch.wrongs(desks)).isEmpty();
        } finally {
            instance.close();
        }
    }

    /** SIGKILL exactly between the counts and the position: a trigger in the database holds the flush there. */
    @Test
    void killedBetweenCountsAndPosition() {
        var counter = new Counter(Kafka.shared());
        var shard = counter.shard(0);                                     // "a" is counted there
        try (var desks = new Desks(counter.kafka, counter.topic)) {
            try (var instance = new Instance(counter.settings(IMPATIENT)).awaitReady()) {
                counter.awaitCounted();
                shard.sql("""
                        CREATE FUNCTION hold() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
                            IF EXISTS (SELECT 1 FROM loans_ever) THEN PERFORM pg_sleep(60); END IF;
                            RETURN NEW;
                        END $$""").update();
                shard.sql("CREATE TRIGGER hold BEFORE UPDATE ON positions FOR EACH ROW EXECUTE FUNCTION hold()").update();
                desks.handIn("a", "a");
                await("the flush to be at the position").atMost(Duration.ofSeconds(9)).pollInterval(Duration.ofMillis(20))
                        .until(() -> shard.sql(HELD).query(Long.class).list().size() == 1);
                instance.kill();
            }
            shard.sql("SELECT pg_terminate_backend(pid::int) FROM (" + HELD + ") held").query(Boolean.class).list();
            await().atMost(Duration.ofSeconds(10)).until(() -> shard.sql(HELD).query(Long.class).list().isEmpty());
            shard.sql("DROP TRIGGER hold ON positions").update();
            try (var next = new Instance(counter.settings(IMPATIENT)).awaitReady()) {
                counter.assertExact(desks);
                assertThat(next.log()).doesNotContain("ERROR");
            }
        }
    }

    private static final String HELD =
            "SELECT pid::bigint AS pid FROM pg_stat_activity WHERE datname = current_database() AND wait_event = 'PgSleep'";

    private static long counted(Counter counter) {
        try {
            return counter.sum("SELECT loans FROM tallies");
        } catch (RuntimeException e) {
            return 0;                                                     // before its first start there is no such table
        }
    }

    /** One freezes with loans in memory, the other takes over; then it wakes up and writes what it has. */
    @Test
    void frozenWhileAnotherTakesOver() throws Exception {
        var counter = new Counter(Kafka.shared());
        try (var first = new Instance(counter.settings(IMPATIENT)).awaitReady(); var burst = new Burst(counter, 5);
             var watch = new Watch(counter)) {
            await("it counts").atMost(Duration.ofSeconds(60)).until(() -> counted(counter) > 0);
            try (var second = new Instance(counter.settings(IMPATIENT)).awaitReady()) {
                for (int turn = 0; turn < 2; turn++) {
                    TimeUnit.MILLISECONDS.sleep(2_700);
                    var frozen = turn == 0 ? first : second;
                    frozen.freeze();
                    var since = Instant.now();
                    await("the other one counts all partitions").atMost(Duration.ofSeconds(60)).until(() -> counter.countedUpTo().isAfter(since));
                    frozen.thaw();
                }
                TimeUnit.SECONDS.sleep(3);
                var desks = burst.end();
                counter.assertExact(desks);
                assertThat(watch.wrongs(desks)).isEmpty();
            }
        }
    }
}
