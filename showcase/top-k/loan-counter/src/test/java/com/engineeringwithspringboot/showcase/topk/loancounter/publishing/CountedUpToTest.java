package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Additions.Sum;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Loan;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Books;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Databases;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Kafka;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Postgres;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Settings;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.TestClock;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What a board or a sheet says about {@code countedUpTo} is true for the figures beside it, while loans come in on every shard and two
 * instances publish. Each partition counts one title; its n-th flush brings two loans, one lent now and one yesterday, and the
 * mark {@code BASE + n ms}. So a figure with that mark has at least n of each.
 */
class CountedUpToTest {

    private static final NetworkTime TIME = new NetworkTime(ZoneId.of("Europe/London"));
    private static final Instant BASE = Instant.parse("2026-12-30T14:00:00.000Z");
    private static final Instant NOW = Instant.parse("2026-12-30T14:07:42.500Z");
    private static final Instant YESTERDAY = Instant.parse("2026-12-29T15:20:00.000Z");
    private static final int FLUSHES = 400;
    private static final AtomicInteger MADE = new AtomicInteger();

    @Test
    void neverMoreThanIsTrue() throws Exception {
        var clock = new TestClock(NOW.toString());
        var settings = Settings.of(Postgres.newShards(4)).loans("counted-up-to-" + MADE.incrementAndGet());
        var snapshots = settings.properties().topics().snapshots();
        Kafka.shared().declare(settings.loans(), 4, Map.of());
        Kafka.shared().declare(snapshots, 1, Map.of());

        var go = new CountDownLatch(1);
        var published = new int[2];
        try (var a = new Instance(settings, clock); var b = new Instance(settings, clock);
             var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var counting = new Counting(a.shards, TIME, clock);
            var titles = titles(a);
            var writers = new ArrayList<Future<?>>();
            for (int partition = 0; partition < 4; partition++) {
                int p = partition;
                writers.add(threads.submit(() -> {
                    go.await(10, TimeUnit.SECONDS);
                    for (int n = 1; n <= FLUSHES; n++) {
                        counting.count(a.shards.of(p), p, List.of(new Loan(titles.get(p), NOW, NOW), new Loan(titles.get(p), YESTERDAY, NOW)),
                                BASE.plusMillis(n));
                    }
                    return null;
                }));
            }
            var publishers = new ArrayList<Future<?>>();
            for (var instance : List.of(a, b)) {
                int which = publishers.size();
                publishers.add(threads.submit(() -> {
                    go.await(10, TimeUnit.SECONDS);
                    while (writers.stream().anyMatch(writer -> !writer.isDone())) {
                        published[which] += instance.publisher.publish() ? 1 : 0;
                    }
                    return null;
                }));
            }
            go.countDown();
            for (var thread : Stream.concat(writers.stream(), publishers.stream()).toList()) {
                thread.get(90, TimeUnit.SECONDS);
            }
            assertThat(a.publisher.publish()).isTrue();

            var all = Sent.all(snapshots);
            assertThat(published[0]).isPositive();
            assertThat(published[1]).isPositive();
            assertThat(all).extracting(Sent::revision).as("one publication after the other").isSorted();
            check(all, titles);

            var newest = Sent.newest(snapshots);
            titles.values().forEach(title -> {
                assertThat(newest.get("board:ever").titles()).containsEntry(title, 2L * FLUSHES);
                assertThat(newest.get("board:last-60-minutes").titles()).containsEntry(title, (long) FLUSHES);
                assertThat(newest.get("sheet:day:2026-12-29").titles()).containsEntry(title, (long) FLUSHES);
            });
            for (var shard : a.shards.all()) {
                assertThat(new Books(shard).lastHour()).isEqualTo(new Books(shard).in(Kind.DAY, "2026-12-30T00:00:00Z"));
            }
            System.out.printf("countedUpTo: %d publications (%d and %d), %d records checked%n", published[0] + published[1] + 1, published[0],
                    published[1], all.size());
        } finally {
            go.countDown();
        }
    }

    /**
     * Whatever is read of a shard in one go is of one moment: after its n-th flush, no more and no less. The oldest mark of four
     * shards would hide it if one of them were a flush off.
     */
    @Test
    void aShardIsReadAtOneMoment() throws Exception {
        var clock = new TestClock(NOW.toString());
        var settings = Settings.of(Postgres.newShards(1)).partitions(1);
        var properties = settings.properties();
        var shards = Databases.open(settings, clock);
        var shard = shards.of(0);
        var reader = new ShardReader(TIME, properties);
        var listed = new Sheets(TIME, properties).listed(NOW);
        var day = listed.stream().filter(sheet -> sheet.id().equals("2026-12-29")).findFirst().orElseThrow();
        var boards = new HashSet<Long>();
        var sheets = new HashSet<Long>();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var counting = new Counting(shards, TIME, clock);
            counting.count(shard, 0, List.of(new Loan("t", NOW, NOW), new Loan("t", YESTERDAY, NOW)), BASE.plusMillis(1));
            var writer = threads.submit(() -> {
                for (int n = 2; n <= FLUSHES; n++) {
                    counting.count(shard, 0, List.of(new Loan("t", NOW, NOW), new Loan("t", YESTERDAY, NOW)), BASE.plusMillis(n));
                }
            });
            while (!writer.isDone()) {
                var read = reader.boards(shard, NOW, listed).orElseThrow();
                long n = flushes(read.progress());
                boards.add(n);
                assertThat(read.windows()).isEqualTo(Map.of(Window.LAST_60_MINUTES, part(n), Window.TODAY, part(n), Window.THIS_MONTH, part(2 * n),
                        Window.EVER, part(2 * n)));
                assertThat(read.sheets().get(day)).isEqualTo(new Sum(n, n));
                assertThat(read.tally().loans()).isEqualTo(2 * n);

                var again = reader.sheets(shard, List.of(day));
                n = flushes(again.progress());
                sheets.add(n);
                assertThat(again.titles().get(day)).containsExactly(new Title("t", n));
                assertThat(again.sums().get(day)).isEqualTo(new Sum(n, n));
            }
            writer.get(60, TimeUnit.SECONDS);
        } finally {
            shards.destroy();
        }
        assertThat(boards).as("moments at which the boards were read").hasSizeGreaterThan(20);
        assertThat(sheets).hasSizeGreaterThan(20);
        System.out.printf("one shard: read at %d and %d different moments of %d%n", boards.size(), sheets.size(), FLUSHES);
    }

    /**
     * The same without luck: the reading is held where it asks for the marks. A flush that comes then has to wait at its first step,
     * the window position, until all of it is read.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nothingIsCountedWhileAShardIsRead(boolean sheets) throws Exception {
        var clock = new TestClock(NOW.toString());
        var settings = Settings.of(Postgres.newShards(1)).partitions(1);
        var shards = Databases.open(settings, clock);
        var shard = shards.of(0);
        var reader = new ShardReader(TIME, settings.properties());
        var listed = new Sheets(TIME, settings.properties()).listed(NOW);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var counting = new Counting(shards, TIME, clock);
            counting.count(shard, 0, List.of(new Loan("t", NOW, NOW)), BASE.plusMillis(1));
            Future<Progress> reading;
            Future<?> flush;
            var url = settings.shards().getFirst();
            try (var holding = Postgres.as("counter", Postgres.PASSWORD, url.substring(url.lastIndexOf('/') + 1))) {
                holding.setAutoCommit(false);
                holding.createStatement().execute("LOCK TABLE positions IN ACCESS EXCLUSIVE MODE");
                reading = threads.submit(() -> sheets ? reader.sheets(shard, listed).progress() : reader.boards(shard, NOW, listed).orElseThrow().progress());
                await("the reading to be held").atMost(Duration.ofSeconds(8)).until(() -> waiting(shard) == 1);
                flush = threads.submit(() -> counting.count(shard, 0, List.of(new Loan("t", NOW, NOW)), BASE.plusMillis(2)));
                await("the flush to wait, too").atMost(Duration.ofSeconds(8)).until(() -> waiting(shard) == 2);
                assertThat(new Books(shard).number("SELECT count(*) FROM pg_locks WHERE NOT granted AND relation = 'positions'::regclass AND locktype = 'relation'"))
                        .as("at the marks: the reading, and no flush that has written its counts").isEqualTo(1);
            }
            assertThat(flushes(reading.get(20, TimeUnit.SECONDS))).isEqualTo(1);
            flush.get(20, TimeUnit.SECONDS);
            assertThat(new Books(shard).mark(0)).isEqualTo(BASE.plusMillis(2));
        } finally {
            shards.destroy();
        }
    }

    private static long waiting(Shard shard) {
        return new Books(shard).number("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'");
    }

    private static long flushes(Progress progress) {
        return Duration.between(BASE, progress.positions().getFirst().countedUpTo()).toMillis();
    }

    private static ShardReader.Part part(long loans) {
        return new ShardReader.Part(loans, List.of(new Title("t", loans)));
    }

    /** One title for each partition. */
    private static Map<Integer, String> titles(Instance instance) {
        var titles = new HashMap<Integer, String>();
        for (int i = 0; titles.size() < 4; i++) {
            var title = "t" + i;
            instance.shards.all().stream().filter(shard -> shard.holds(title)).forEach(shard -> titles.putIfAbsent(shard.index(), title));
        }
        return titles;
    }

    private static void check(List<Sent> all, Map<Integer, String> titles) {
        var sheets = new HashMap<String, Sent>();
        for (var sent : all) {
            if (sent.key().startsWith("board:")) {
                holds(sent, titles, sent.key().equals("board:ever") || sent.key().equals("board:this-month") ? 2 : 1, sent.json().required("countedUpTo").asString());
                assertThat(sent.json().required("loans").asLong()).as("the total is of the same moment as the list")
                        .isEqualTo(sent.titles().values().stream().mapToLong(Long::longValue).sum());
            } else if (sent.key().equals("sheet:day:2026-12-29") || sent.key().equals("sheet:hour:2026-12-29T15Z")) {
                holds(sent, titles, 1, sent.json().required("countedUpTo").asString());
                assertThat(sent.json().required("loans").asLong()).isEqualTo(sent.titles().values().stream().mapToLong(Long::longValue).sum());
                assertThat(sent.json().required("cameInLater")).isEqualTo(sent.json().required("loans"));
                sheets.put(sent.key(), sent);
            } else if (sent.key().equals("sheets")) {
                for (var entry : sent.json().required("sheets")) {
                    var sheet = sheets.get("sheet:" + entry.required("kind").asString() + ":" + entry.required("id").asString());
                    if (sheet != null) {
                        assertThat(entry.required("revision").asLong()).isEqualTo(sheet.revision());
                        assertThat(entry.required("loans")).isEqualTo(sheet.json().required("loans"));
                        holds(sheet, titles, 1, sent.json().required("countedUpTo").asString());          // events.md: it holds for it, too
                    }
                }
            }
        }
        assertThat(sheets).hasSize(2);
    }

    private static void holds(Sent sent, Map<Integer, String> titles, long loansPerFlush, String countedUpTo) {
        long flushes = Duration.between(BASE, Instant.parse(countedUpTo)).toMillis();
        var counted = sent.titles();
        titles.values().forEach(title -> assertThat(counted.getOrDefault(title, 0L)).as("%s of revision %d, %s", sent.key(), sent.revision(), title)
                .isGreaterThanOrEqualTo(flushes * loansPerFlush));
    }
}
