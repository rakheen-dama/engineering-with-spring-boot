package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shards;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Books;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Databases;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.TestClock;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Vectors;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** contracts/counting.md, "The flush": what one shard has after it. */
class FlushTest {

    private static final Instant NOW = Instant.parse("2026-12-30T14:07:42.500Z");
    private static final NetworkTime TIME = new NetworkTime(ZoneId.of("Europe/London"));

    private final TestClock clock = new TestClock(NOW.toString());
    private final FlushWriter writer = new FlushWriter(TIME, clock);
    private Shards shards;
    private Shard shard;
    private Books books;

    @BeforeEach
    void aNewShard() {
        shards = Databases.fresh(1, clock);
        shard = shards.of(0);
        books = new Books(shard);
        books.begin(0, 0);
    }

    @AfterEach
    void close() {
        shards.destroy();
    }

    /** A part of a copy; its loans get the offsets from {@code offset} on. */
    private static CopyPart copy(String key, String copy, boolean first, long offset, Loan... loans) {
        var part = new CopyPart(0, key, copy, loans.length == 0 ? NOW : loans[0].receivedAt(), offset);
        for (var loan : loans) {
            part.add(offset++, loan, first, TIME);
            first = false;
        }
        return part;
    }

    private static Loan loan(String title, String loanedAt) {
        return new Loan(title, Instant.parse(loanedAt), NOW);
    }

    private static Flush flush(long from, long to, CopyPart... copies) {
        return new Flush(List.of(new Step(0, "T1", from, to, null)), List.of(copies), List.of());
    }

    static List<Arguments> requests() {
        return Vectors.cases("counting", "requests");
    }

    @ParameterizedTest
    @MethodSource("requests")
    void everyRequestCountsOnce(JsonNode one) {
        var results = new ArrayList<String>();
        for (var flush : one.required("flushes")) {
            var copies = new ArrayList<CopyPart>();
            for (var copy : flush.required("copies")) {
                var loans = new ArrayList<Loan>();
                copy.required("loans").forEach(pair -> {
                    for (int i = 0; i < pair.get(1).asInt(); i++) {
                        loans.add(new Loan(pair.get(0).asString(), NOW, NOW));
                    }
                });
                copies.add(copy(copy.required("requestKey").asString(), copy.required("copy").asString(), copy.required("first").asBoolean(),
                        flush.required("from").asLong(), loans.toArray(Loan[]::new)));
            }
            try {
                writer.write(shard, flush(flush.required("from").asLong(), flush.required("to").asLong(), copies.toArray(CopyPart[]::new)));
                results.add("WRITTEN");
            } catch (PositionMoved e) {
                results.add("ROLLED_BACK");
            }
        }
        var counts = new TreeMap<String, Long>();
        one.required("counts").properties().forEach(entry -> counts.put(entry.getKey(), entry.getValue().asLong()));

        assertThat(results).isEqualTo(texts(one.required("results")));
        assertThat(books.ever()).isEqualTo(counts);
        assertThat(books.lastHour()).isEqualTo(counts);
        assertThat(books.in(Kind.MONTH, "2026-12-01T00:00:00Z")).isEqualTo(counts);
        assertThat(books.number("SELECT loans FROM tallies")).isEqualTo(one.required("loans").asLong());
        assertThat(books.number("SELECT repeats FROM tallies")).isEqualTo(one.required("repeats").asLong());
        assertThat(books.position(0)).isEqualTo(one.required("position").asLong());
    }

    private static List<String> texts(JsonNode array) {
        var texts = new ArrayList<String>();
        array.forEach(text -> texts.add(text.asString()));
        return texts;
    }

    /** The window's cases in which it only moves before the loans come. Those in which loans move with it are the publisher's. */
    @ParameterizedTest
    @MethodSource("windows")
    void theLast60Minutes(JsonNode one) {
        long minute = one.required("minute").asLong();
        long offset = 0;
        for (var step : one.required("steps")) {
            minute = step.path("moveTo").asLong(minute);
            books.window(minute(minute));
            var loans = new ArrayList<Loan>();
            step.path("count").forEach(some -> {
                for (int i = 0; i < some.get(2).asInt(); i++) {
                    loans.add(new Loan(some.get(0).asString(), minute(some.get(1).asLong()), NOW));
                }
            });
            writer.write(shard, flush(offset, offset + 9, copy("k" + offset, "a", true, offset, loans.toArray(Loan[]::new))));
            offset += 9;
        }
        var titles = new TreeMap<String, Long>();
        one.required("titles").properties().forEach(entry -> titles.put(entry.getKey(), entry.getValue().asLong()));
        assertThat(books.lastHour()).isEqualTo(titles);
        assertThat(books.number("SELECT count(*) FROM loans_by_minute WHERE minute < '" + minute(one.required("from").asLong()) + "'"))
                .as("minutes that never come back").isZero();
    }

    static List<Arguments> windows() {
        return Vectors.cases("counting", "window").stream().filter(one -> {
            var steps = ((org.junit.jupiter.api.Named<?>) one.get()[0]).getPayload() instanceof JsonNode json ? json.required("steps") : null;
            boolean counted = false;
            for (var step : steps) {
                if (counted && step.has("moveTo")) {
                    return false;
                }
                counted |= step.has("count");
            }
            return true;
        }).toList();
    }

    private static Instant minute(long number) {
        return Instant.parse("2026-12-30T00:00:00Z").plus(number, ChronoUnit.MINUTES);
    }

    /** One loan in every table and total, by when it was lent and not by when it came. */
    @Test
    void whereALoanGoes() {
        writer.write(shard, flush(0, 9, copy("k", "a", true, 0,
                loan("now", "2026-12-30T14:07:59.999Z"), loan("now", "2026-12-30T14:07:00.000Z"),
                loan("oldest", "2026-12-30T13:08:00.000Z"),
                loan("a-minute-too-old", "2026-12-30T13:07:59.999Z"),
                loan("ahead", "2026-12-30T14:08:30.000Z"),
                loan("summer", "2026-06-30T23:00:00.000Z"))));
        assertThat(books.lastHour()).isEqualTo(Map.of("now", 2L, "oldest", 1L));
        assertThat(books.in(Kind.MINUTE, "2026-12-30T14:07:00Z")).isEqualTo(Map.of("now", 2L));
        assertThat(books.in(Kind.MINUTE, "2026-12-30T14:08:00Z")).as("waits").isEqualTo(Map.of("ahead", 1L));
        assertThat(books.in(Kind.MINUTE, "2026-12-30T13:07:00Z")).as("never comes back").isEmpty();
        assertThat(books.in(Kind.HOUR, "2026-12-30T14:00:00Z")).isEqualTo(Map.of("now", 2L, "ahead", 1L));
        assertThat(books.in(Kind.HOUR, "2026-12-30T13:00:00Z")).isEqualTo(Map.of("oldest", 1L, "a-minute-too-old", 1L));
        assertThat(books.in(Kind.DAY, "2026-12-30T00:00:00Z")).hasSize(4);
        assertThat(books.in(Kind.DAY, "2026-06-30T23:00:00Z")).as("1 July in London").isEqualTo(Map.of("summer", 1L));
        assertThat(books.in(Kind.MONTH, "2026-06-30T23:00:00Z")).isEqualTo(Map.of("summer", 1L));
        assertThat(books.ever()).hasSize(5);

        assertThat(books.totals(Kind.MINUTE)).containsExactly("2026-12-30T13:08:00Z 1 0", "2026-12-30T14:07:00Z 2 0", "2026-12-30T14:08:00Z 1 0");
        assertThat(books.totals(Kind.HOUR)).containsExactly("2026-06-30T23:00:00Z 1 1", "2026-12-30T13:00:00Z 2 2", "2026-12-30T14:00:00Z 3 0");
        assertThat(books.totals(Kind.DAY)).containsExactly("2026-06-30T23:00:00Z 1 1", "2026-12-30T00:00:00Z 5 0");
        assertThat(books.totals(Kind.MONTH)).containsExactly("2026-06-30T23:00:00Z 1 1", "2026-12-01T00:00:00Z 5 0");
        assertThat(books.totals(Kind.EVER)).containsExactly("1970-01-01T00:00:00Z 6 0");
    }

    static List<Arguments> later() {
        return Vectors.cases("windows", "later");
    }

    @ParameterizedTest
    @MethodSource("later")
    void cameInLater(JsonNode one) {
        var loan = new Loan("x", Instant.parse(one.required("loanedAt").asString()), Instant.parse(one.required("receivedAt").asString()));
        writer.write(shard, flush(0, 1, copy("k", "a", true, 0, loan)));
        assertThat(shard.db().sql("SELECT kind FROM window_totals WHERE came_in_later = 1").query(String.class).list())
                .containsExactlyInAnyOrderElementsOf(texts(one.required("laterFor")));
        assertThat(books.number("SELECT sum(came_in_later) FROM window_totals")).isEqualTo(one.required("laterFor").size());
    }

    /** The lesson's episode 4: rows follow the titles, not the loans. */
    @Test
    void aRowPerTitleHoweverManyLoans() {
        var part = new CopyPart(0, "k", "a", NOW, 0);
        for (int i = 0; i < 10_000; i++) {
            part.add(i, loan("t" + i % 50, "2026-12-30T14:0" + i % 5 + ":00.000Z"), i == 0, TIME);
        }
        writer.write(shard, flush(0, 10_001, part));
        assertThat(books.number("SELECT sum(loans) FROM loans_ever")).isEqualTo(10_000);
        long rows = books.number("SELECT row_updates FROM tallies");
        assertThat(rows).isEqualTo(books.number("""
                SELECT (SELECT count(*) FROM loans_by_minute) + (SELECT count(*) FROM loans_last_hour) + (SELECT count(*) FROM loans_by_hour)
                     + (SELECT count(*) FROM loans_by_day) + (SELECT count(*) FROM loans_by_month) + (SELECT count(*) FROM loans_ever)
                     + (SELECT count(*) FROM window_totals) + (SELECT count(*) FROM request_keys)"""));
        assertThat(rows).isLessThan(1_000);
    }

    /** Gap 9: also if somebody has recreated the topic, or the position isn't there. */
    @Test
    void onlyFromWhereItBegan() {
        for (var step : List.of(new Step(0, "T2", 0, 5, NOW), new Step(0, "T1", 1, 5, NOW), new Step(1, "T1", 0, 5, NOW))) {
            var copy = new CopyPart(step.partition(), "k", "a", NOW, step.from());
            copy.add(step.from(), loan("x", "2026-12-30T14:07:00.000Z"), true, TIME);
            assertThatThrownBy(() -> writer.write(shard, new Flush(List.of(step), List.of(copy), List.of()))).isInstanceOf(PositionMoved.class);
        }
        assertThat(books.ever()).isEmpty();
        assertThat(books.number("SELECT count(*) FROM request_keys")).isZero();
        assertThat(books.number("SELECT loans + repeats + row_updates FROM tallies")).isZero();
        assertThat(books.position(0)).isZero();
        assertThat(books.mark(0)).isNull();
    }

    /** Loans that don't lie between the flush's positions: whoever put it together has lost count, so nothing of it is true. */
    @Test
    void loansFromSomewhereElse() {
        var copy = copy("k", "a", true, 3, loan("x", "2026-12-30T14:07:00.000Z"), loan("y", "2026-12-30T14:07:00.000Z"));
        books.begin(1, 0);
        for (var step : List.of(new Step(0, "T1", 0, 0, NOW), new Step(0, "T1", 0, 4, NOW), new Step(1, "T1", 0, 9, NOW))) {
            assertThatThrownBy(() -> writer.write(shard, new Flush(List.of(step), List.of(copy), List.of()))).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> writer.write(shard, new Flush(List.of(step), List.of(), List.of(new Unreadable(0, 4, null, null, NOW, NOW)))))
                    .isInstanceOf(IllegalStateException.class);
        }
        shard.db().sql("UPDATE positions SET next_offset = 4 WHERE partition = 0").update();
        assertThatThrownBy(() -> writer.write(shard, flush(4, 9, copy))).as("begun before the flush").isInstanceOf(IllegalStateException.class);
        assertThat(books.ever()).isEmpty();
        assertThat(books.number("SELECT count(*) FROM set_aside")).isZero();
        assertThat(books.position(0)).isEqualTo(4);
        assertThat(books.mark(0)).isNull();
    }

    @Test
    void theMarkNeverGoesBack() {
        writer.write(shard, new Flush(List.of(new Step(0, "T1", 0, 0, NOW)), List.of(), List.of()));
        assertThat(books.mark(0)).isEqualTo(NOW);
        writer.write(shard, new Flush(List.of(new Step(0, "T1", 0, 1, NOW.minusSeconds(5))), List.of(), List.of()));
        writer.write(shard, new Flush(List.of(new Step(0, "T1", 1, 2, null)), List.of(), List.of()));
        assertThat(books.mark(0)).isEqualTo(NOW);
        assertThat(books.position(0)).isEqualTo(2);
    }

    /** Several partitions on one shard: the request is claimed once for all of them, and counts whole. */
    @Test
    void twoPartitionsOnOneShard() {
        books.begin(4, 10);
        var here = copy("k", "a", true, 0, loan("x", "2026-12-30T14:07:00.000Z"));
        var there = new CopyPart(4, "k", "a", NOW, 10);
        there.add(10, loan("y", "2026-12-30T14:07:00.000Z"), false, TIME);
        var again = new CopyPart(4, "k", "b", NOW, 11);
        again.add(11, loan("y", "2026-12-30T14:07:00.000Z"), false, TIME);
        writer.write(shard, new Flush(List.of(new Step(0, "T1", 0, 2, NOW), new Step(4, "T1", 10, 13, null)), List.of(here, there, again), List.of()));
        assertThat(books.ever()).isEqualTo(Map.of("x", 1L, "y", 1L));
        assertThat(List.of(books.position(0), books.position(4))).containsExactly(2L, 13L);
        assertThat(books.mark(0)).isEqualTo(NOW);
        assertThat(books.mark(4)).isNull();
    }

    // ---------------------------------------------------------------- set aside (gap 1)

    /** A date that Postgres refuses: only its own request is set aside, and it can't stop the others. */
    @Test
    void whatTheDatabaseRefusesIsSetAside() {
        var bad = copy("qa-1:bad:f", "a", true, 3, loan("x", "0000-01-01T00:00:00.000Z"), loan("y", "2026-12-30T14:00:00.000Z"));
        writer.write(shard, new Flush(List.of(new Step(0, "T1", 0, 9, NOW)), List.of(
                copy("k1", "a", true, 0, loan("x", "2026-12-30T14:07:00.000Z"), loan("z", "2026-12-30T14:07:00.000Z")), bad,
                copy("k2", "a", true, 6, loan("x", "2026-12-30T14:07:00.000Z")),
                copy("k1", "b", true, 7, loan("x", "2026-12-30T14:07:00.000Z"))), List.of()));

        assertThat(books.ever()).isEqualTo(Map.of("x", 2L, "z", 1L));
        assertThat(books.totals(Kind.EVER)).containsExactly("1970-01-01T00:00:00Z 3 0");
        assertThat(books.rows("SELECT loans, repeats FROM tallies")).containsExactly("(3,1)");
        assertThat(books.position(0)).isEqualTo(9);
        assertThat(books.mark(0)).isEqualTo(NOW);
        assertThat(books.rows("SELECT request_key FROM request_keys ORDER BY 1")).as("its claim is gone, too").containsExactly("(k1)", "(k2)");
        assertThat(books.rows("""
                SELECT partition, first_offset, last_offset, request_key, copy, loans, reason, set_aside_at = '2026-12-30T14:07:42.500Z' AS at FROM set_aside"""))
                .containsExactly("(0,3,4,qa-1:bad:f,a,2,refused-by-database,t)");
        assertThat(Missing.all(shard.db())).as("a year Postgres doesn't have is written as 1970")
                .containsExactly(new Missing(Instant.EPOCH, Instant.parse("2026-12-30T14:00:00.001Z")));
        writer.write(shard, flush(9, 10, copy("k3", "a", true, 9, loan("x", "2026-12-30T14:07:00.000Z"))));
        assertThat(books.ever()).containsEntry("x", 3L);
    }

    /** Refused for a count that is full, not for the loan itself. */
    @Test
    void aCountThatCannotGrow() {
        shard.db().sql("INSERT INTO loans_ever VALUES ('full', 9223372036854775807)").update();
        writer.write(shard, flush(0, 3, copy("k1", "a", true, 0, loan("full", "2026-12-30T14:07:00.000Z")),
                copy("k2", "a", true, 1, loan("x", "2026-12-30T14:07:00.000Z"))));
        assertThat(books.ever()).containsEntry("x", 1L);
        assertThat(books.in(Kind.DAY, "2026-12-30T00:00:00Z")).isEqualTo(Map.of("x", 1L));
        assertThat(Missing.all(shard.db())).containsExactly(
                new Missing(Instant.parse("2026-12-30T14:07:00Z"), Instant.parse("2026-12-30T14:07:00.001Z")));
    }

    /** Somebody else has counted this already: a refusal must not hide it. */
    @Test
    void refusedAndNotFromWhereItBegan() {
        assertThatThrownBy(() -> writer.write(shard, flush(5, 6, copy("k", "a", true, 5, loan("x", "0000-01-01T00:00:00.000Z")))))
                .isInstanceOf(PositionMoved.class);
        assertThat(books.number("SELECT count(*) FROM set_aside")).isZero();
    }

    @Test
    void whatCannotBeReadIsSetAside() {
        var from = NOW.minus(7, ChronoUnit.DAYS);
        writer.write(shard, new Flush(List.of(new Step(0, "T1", 0, 3, null)), List.of(copy("k", "a", true, 1, loan("x", "2026-12-30T14:07:00.000Z"))),
                List.of(new Unreadable(0, 0, null, null, from, NOW))));
        assertThat(books.ever()).isEqualTo(Map.of("x", 1L));
        assertThat(books.rows("SELECT partition, first_offset, last_offset, request_key, copy, loans, reason FROM set_aside"))
                .containsExactly("(0,0,0,,,1,unreadable)");
        assertThat(Missing.all(shard.db())).containsExactly(new Missing(from, NOW));
    }
}
