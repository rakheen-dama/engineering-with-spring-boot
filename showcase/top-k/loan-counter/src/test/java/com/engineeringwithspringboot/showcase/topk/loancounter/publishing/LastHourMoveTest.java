package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Loan;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shards;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Sql;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Books;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Databases;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.TestClock;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Vectors;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.LastHour;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** The last 60 minutes, moved on: always the sum of the minute rows that are in the window. */
class LastHourMoveTest {

    private static final NetworkTime TIME = new NetworkTime(ZoneId.of("Europe/London"));
    private static final Instant ZERO = Instant.parse("2026-12-30T00:00:00Z");

    private final TestClock clock = new TestClock("2026-12-30T16:40:30.000Z");          // in minute 1000
    private Shards shards;
    private Shard shard;
    private Books books;
    private Counting counting;

    @BeforeEach
    void aNewShard() {
        shards = Databases.fresh(1, clock);
        shard = shards.of(0);
        books = new Books(shard);
        counting = new Counting(shards, TIME, clock);
    }

    @AfterEach
    void close() {
        shards.destroy();
    }

    static List<Arguments> window() {
        return Vectors.cases("counting", "window");
    }

    private static Instant minute(long number) {
        return ZERO.plus(number, ChronoUnit.MINUTES);
    }

    private boolean moveTo(long number) {
        return shard.write(minute -> LastHourMove.to(shard.db(), minute, minute(number)));
    }

    private LastHour position() {
        return shard.write(LastHour::new);
    }

    /** What the running sum has to be: worked out from the minute rows, each time anew. */
    private void itAddsUp() {
        shard.write(minute -> {
            var window = new LastHour(minute);
            var sums = new TreeMap<String, Long>();
            shard.db().sql("SELECT minute, title_id, loans FROM loans_by_minute").query(row -> {
                if (window.holds(row.getObject("minute", OffsetDateTime.class).toInstant())) {
                    sums.merge(row.getString("title_id"), row.getLong("loans"), Long::sum);
                }
            });
            assertThat(books.lastHour()).isEqualTo(sums);
            return null;
        });
    }

    @ParameterizedTest
    @MethodSource("window")
    void theVectors(JsonNode one) {
        books.window(minute(one.required("minute").asLong()));
        for (var step : one.required("steps")) {
            if (step.has("moveTo")) {
                moveTo(step.required("moveTo").asLong());
            }
            var loans = new ArrayList<Loan>();
            step.path("count").forEach(some -> {
                for (int i = 0; i < some.get(2).asInt(); i++) {
                    loans.add(new Loan(some.get(0).asString(), minute(some.get(1).asLong()), clock.instant()));
                }
            });
            counting.count(shard, 0, loans, null);
        }
        var titles = new HashMap<String, Long>();
        one.required("titles").properties().forEach(entry -> titles.put(entry.getKey(), entry.getValue().asLong()));
        assertThat(books.lastHour()).isEqualTo(titles);
        assertThat(position().start()).isEqualTo(minute(one.required("from").asLong()));
        assertThat(position().minute()).isEqualTo(minute(one.required("to").asLong()));
        itAddsUp();
    }

    /** Loans of every age and moves of every length, one after the other. */
    @Test
    void whateverTheOrder() {
        var random = new Random(7);
        long at = 1000;
        for (int round = 0; round < 60; round++) {
            var loans = new ArrayList<Loan>();
            for (int i = random.nextInt(40); i > 0; i--) {
                loans.add(new Loan("t" + random.nextInt(9), minute(at + 1 - random.nextInt(75)), clock.instant()));
            }
            counting.count(shard, 0, loans, null);
            at += new int[] {0, 1, 1, 1, 2, 7, 30, 59, 60, 61, 90}[random.nextInt(11)];
            assertThat(moveTo(at)).isTrue();
            itAddsUp();
        }
        assertThat(moveTo(at - 1)).as("back").isFalse();
        assertThat(position().minute()).isEqualTo(minute(at));
    }

    /** Counting and two publishers at once, all from the same moment on. */
    @Test
    void whileLoansComeIn() throws Exception {
        var go = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var writer = threads.submit(() -> {
                go.await(10, TimeUnit.SECONDS);
                var random = new Random(3);
                for (int i = 0; i < 250; i++) {
                    var loans = new ArrayList<Loan>();
                    for (int n = 0; n < 5; n++) {
                        loans.add(new Loan("t" + random.nextInt(5), minute(1000 + i / 4 - random.nextInt(65)), clock.instant()));
                    }
                    counting.count(shard, 0, loans, null);
                }
                return null;
            });
            var movers = new ArrayList<Future<?>>();
            for (int mover = 0; mover < 2; mover++) {
                movers.add(threads.submit(() -> {
                    go.await(10, TimeUnit.SECONDS);
                    for (int to = 1000; to < 1065; to++) {
                        moveTo(to);
                    }
                    return null;
                }));
            }
            go.countDown();
            writer.get(60, TimeUnit.SECONDS);
            for (var mover : movers) {
                mover.get(60, TimeUnit.SECONDS);
            }
        } finally {
            go.countDown();
        }
        assertThat(position().minute()).isEqualTo(minute(1064));
        assertThat(books.number("SELECT loans FROM loans_ever ORDER BY loans DESC LIMIT 1")).isPositive();
        itAddsUp();
    }

    /** The lesson's episode 9: a move reads the minutes that come and go, not the hour. */
    @Test
    void aMoveReadsTwoMinutes() {
        shard.db().sql("""
                INSERT INTO loans_by_minute (minute, title_id, loans)
                SELECT '2026-12-30T00:00:00Z'::timestamptz + m * interval '1 minute', 't' || t, 1
                FROM generate_series(941, 1001) m, generate_series(1, 200) t""").update();
        shard.db().sql("ANALYZE loans_by_minute").update();
        var plan = String.join("\n", shard.db().sql("EXPLAIN (ANALYZE, BUFFERS OFF, TIMING OFF) " + LastHourMove.CHANGES)
                .params(Stream.of(minute(1001), minute(1002), minute(941), minute(942)).map(at -> (Object) Sql.at(at)).toList())
                .query(String.class).list());
        long read = plan.lines().filter(line -> line.contains("Scan")).mapToLong(LastHourMoveTest::rows).sum();
        assertThat(read).as(plan).isBetween(400L, 1_000L);
        assertThat(plan).doesNotContain("Rows Removed");
    }

    private static long rows(String line) {
        var actual = Pattern.compile("actual rows=([0-9.]+) loops=([0-9]+)").matcher(line);
        return actual.find() ? (long) (Double.parseDouble(actual.group(1)) * Long.parseLong(actual.group(2))) : 0;
    }
}
