package com.engineeringwithspringboot.showcase.topk.loancounter.shards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loancounter.support.Databases;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Postgres;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Settings;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.TestClock;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Vectors;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** contracts/counting.md, "The shards" and "Connections". */
class ShardsTest {

    private static final TestClock CLOCK = new TestClock("2026-12-30T14:07:42.500Z");

    @Test
    void theSameDatabasesAgain() {
        var settings = Settings.of(Postgres.newShards(4));
        for (int start = 0; start < 2; start++) {
            var shards = Databases.open(settings, CLOCK);
            assertThat(shards.all()).extracting(Shard::index).containsExactly(0, 1, 2, 3);
            assertThat(shards.of(6)).isSameAs(shards.all().get(2));
            shards.destroy();
        }
    }

    /** What the tables were made for can't change under them; the message says what did. */
    @Test
    void anotherIdentityDoesNotStart() {
        var urls = Postgres.newShards(2);
        var made = Settings.of(urls);
        Databases.open(made, CLOCK).destroy();
        refuses(made.zone("Europe/Oslo"), "NETWORK_TIME_ZONE", "Europe/London");
        refuses(made.partitions(8), "4 partitions, not 8");
        refuses(Settings.of(urls.reversed()), "COUNTER_DB_URLS: the order");
        refuses(Settings.of(urls.subList(0, 1)), "one of 2 shards, not of 1");
        Databases.open(made, CLOCK).destroy();
    }

    private static void refuses(Settings settings, String... why) {
        assertThatThrownBy(() -> Databases.open(settings, CLOCK)).isInstanceOf(CannotCount.class).hasMessageContainingAll(why);
    }

    /** One shard isn't there at the start: the others are ready, nobody gets that one, and it is found once it is there. */
    @Test
    void aShardThatComesLater() throws Exception {
        var urls = Postgres.newShards(2);
        allowConnections(urls.get(1), false);
        var prepared = Collections.synchronizedList(new ArrayList<Integer>());
        var shards = Databases.notStarted(Settings.of(urls), CLOCK, shard -> prepared.add(shard.index()));
        try {
            shards.start();
            await().atMost(Duration.ofSeconds(20)).until(() -> !prepared.isEmpty());
            assertThatThrownBy(shards::all).isInstanceOf(ShardNotReady.class);
            await().atMost(Duration.ofSeconds(20)).ignoreExceptions().until(() -> shards.of(0) != null);
            assertThat(shards.of(0).index()).isZero();
            assertThatThrownBy(() -> shards.of(1)).isInstanceOf(ShardNotReady.class);
            allowConnections(urls.get(1), true);
            await().atMost(Duration.ofSeconds(20)).ignoreExceptions().untilAsserted(() -> assertThat(shards.all()).hasSize(2));
            assertThat(prepared).containsExactly(0, 1);
        } finally {
            shards.destroy();
        }
    }

    private static void allowConnections(String url, boolean allowed) throws Exception {
        try (var connection = Postgres.as("postgres", "postgres", "postgres"); var statement = connection.createStatement()) {
            statement.execute("ALTER DATABASE " + url.substring(url.lastIndexOf('/') + 1) + " ALLOW_CONNECTIONS " + allowed);
        }
    }

    /** Whatever a preparation throws is tried again, except for what trying again doesn't mend. */
    @Test
    void aPreparationThatFails() {
        var tries = new ArrayList<Integer>();
        var shards = Databases.open(Settings.of(Postgres.newShards(1)), CLOCK, shard -> {
            tries.add(shard.index());
            if (tries.size() == 1) {
                throw new IllegalStateException("the first time");
            }
        });
        try {
            await().atMost(Duration.ofSeconds(20)).ignoreExceptions().untilAsserted(() -> assertThat(shards.all()).hasSize(1));
            assertThat(tries).hasSize(2);
        } finally {
            shards.destroy();
        }
        assertThatThrownBy(() -> Databases.open(Settings.of(Postgres.newShards(1)), CLOCK, shard -> {
            throw new CannotCount("that file makes no sense");
        })).isInstanceOf(CannotCount.class).hasMessage("that file makes no sense");
    }

    /** Gap 15: the window position first. While one writer is at it, the next hasn't done anything yet. */
    @Test
    void writersComeOneAfterTheOther() throws Exception {
        var shards = Databases.fresh(1, CLOCK);
        var shard = shards.of(0);
        var began = Collections.synchronizedList(new ArrayList<String>());
        var inside = new CountDownLatch(1);
        var goOn = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = threads.submit(() -> shard.write(minute -> {
                began.add("first");
                inside.countDown();
                hold(goOn);
                began.add("first is done");
                return minute;
            }));
            assertThat(inside.await(10, TimeUnit.SECONDS)).isTrue();
            var second = threads.submit(() -> shard.write(minute -> began.add("second")));
            await().atMost(Duration.ofSeconds(10)).until(() -> shard.db().sql("""
                    SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'""")
                    .query(Long.class).single() == 1);
            goOn.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).as("the clock's, when there was none")
                    .isEqualTo(Instant.parse("2026-12-30T14:07:00Z"));
            second.get(10, TimeUnit.SECONDS);
            assertThat(began).containsExactly("first", "first is done", "second");
        } finally {
            goOn.countDown();
            shards.destroy();
        }
    }

    private static void hold(CountDownLatch latch) {
        try {
            latch.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The publisher holds a lock on shard 0 while it writes there. */
    @Test
    void aWriteInsideATransactionIsOneOfItsOwn() {
        var shards = Databases.fresh(1, CLOCK);
        var shard = shards.of(0);
        try {
            assertThatThrownBy(() -> shard.transaction(() -> {
                shard.db().sql("INSERT INTO imports VALUES ('outside', now())").update();
                shard.write(minute -> shard.db().sql("INSERT INTO imports VALUES ('inside', now())").update());
                throw new IllegalStateException("the outer one ends badly");
            })).hasMessage("the outer one ends badly");
            assertThat(shard.db().sql("SELECT name FROM imports").query(String.class).list()).containsExactly("inside");
        } finally {
            shards.destroy();
        }
    }

    @Test
    void titlesAreOnTheShardOfTheirPartition() {
        var shards = Databases.fresh(4, CLOCK);
        var three = Databases.fresh(3, CLOCK);
        try {
            for (var title : Vectors.file("shards").required("titles")) {
                int partition = title.required("partition").asInt();
                assertThat(holding(shards, title.required("titleId").asString())).containsExactly(partition);
                assertThat(holding(three, title.required("titleId").asString())).containsExactly(partition % 3);
            }
            assertThat(three.of(0).partitions()).containsExactly(0, 3);
        } finally {
            shards.destroy();
            three.destroy();
        }
    }

    private static List<Integer> holding(Shards shards, String titleId) {
        return shards.all().stream().filter(shard -> shard.holds(titleId)).map(Shard::index).toList();
    }
}
