package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shards;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Books;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Databases;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Postgres;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Settings;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.TestClock;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** contracts/counting.md, "Clearing up": what is kept, and for how long. */
class ClearingUpTest {

    private final TestClock clock = new TestClock("2026-12-30T14:07:42.500Z");
    private final Settings settings = Settings.of(Postgres.newShards(1)).partitions(2);
    private Shards shards;
    private Shard shard;
    private Books books;
    private ClearingUp clearingUp;

    @BeforeEach
    void aNewShard() {
        shards = Databases.open(settings, clock);
        shard = shards.of(0);
        books = new Books(shard);
        clearingUp = new ClearingUp(shards, settings.properties());
        books.window(Instant.parse("2026-12-30T14:07:00Z"));
    }

    @AfterEach
    void close() {
        shards.destroy();
    }

    private void minute(String at) {
        shard.db().sql("INSERT INTO loans_by_minute VALUES ('" + at + "', 'x', 1)").update();
        shard.db().sql("INSERT INTO window_totals VALUES ('minute', '" + at + "', 1, 0)").update();
    }

    private void hour(String at) {
        shard.db().sql("INSERT INTO loans_by_hour VALUES ('" + at + "', 'x', 1)").update();
        shard.db().sql("INSERT INTO window_totals VALUES ('hour', '" + at + "', 1, 0)").update();
    }

    /** The window begins at 13:08; two hours before it is 11:08, and the chunk with 11:08 begins at 11:00. */
    @Test
    void minutesLeaveTwoHoursBehindTheWindow() {
        minute("2026-12-30T10:59:00Z");
        minute("2026-12-30T11:00:00Z");
        minute("2026-12-30T11:08:00Z");
        minute("2026-12-30T14:07:00Z");
        clearingUp.run();
        assertThat(books.number("SELECT count(*) FROM loans_by_minute WHERE minute < '2026-12-30T11:00:00Z'")).isZero();
        assertThat(books.number("SELECT count(*) FROM loans_by_minute")).isEqualTo(3);
        assertThat(books.totals(Kind.MINUTE)).containsExactly("2026-12-30T11:08:00Z 1 0", "2026-12-30T14:07:00Z 1 0");
    }

    @Test
    void hoursLeaveAfterFiveWeeksAndTheRestStays() {
        hour("2026-11-01T10:00:00Z");
        hour("2026-11-25T15:00:00Z");
        hour("2026-12-30T14:00:00Z");
        shard.db().sql("INSERT INTO loans_by_day VALUES ('2020-01-01T00:00:00Z', 'x', 1)").update();
        shard.db().sql("INSERT INTO window_totals VALUES ('day', '2020-01-01T00:00:00Z', 1, 0), ('ever', '1970-01-01T00:00:00Z', 1, 0)").update();
        clearingUp.run();
        assertThat(books.rows("SELECT hour AT TIME ZONE 'UTC' FROM loans_by_hour ORDER BY 1"))
                .containsExactly("(\"2026-11-25 15:00:00\")", "(\"2026-12-30 14:00:00\")");
        assertThat(books.totals(Kind.HOUR)).hasSize(2);
        assertThat(books.totals(Kind.DAY)).hasSize(1);
        assertThat(books.totals(Kind.EVER)).hasSize(1);
        assertThat(books.number("SELECT count(*) FROM loans_by_day")).isEqualTo(1);
    }

    private void key(String key, String receivedAt) {
        shard.db().sql("INSERT INTO request_keys VALUES ('" + key + "', 'a', '" + receivedAt + "')").update();
    }

    private void position(int partition, String mark) {
        shard.db().sql("INSERT INTO positions VALUES (" + partition + ", 'T1', 5, " + (mark == null ? "NULL" : "'" + mark + "'") + ")").update();
    }

    /** Gap 7: 8 days, by the oldest mark and never by the clock. */
    @Test
    void keysAreKeptForEightDaysBeforeTheOldestMark() {
        key("old", "2026-12-20T10:00:00Z");
        key("8 days", "2026-12-21T10:00:00Z");
        key("less", "2026-12-21T10:00:00.001Z");
        clearingUp.run();
        assertThat(books.number("SELECT count(*) FROM request_keys")).as("nothing read yet").isEqualTo(3);
        position(0, "2026-12-29T10:00:00Z");
        clearingUp.run();
        assertThat(books.number("SELECT count(*) FROM request_keys")).as("one partition isn't read yet").isEqualTo(3);
        position(1, null);
        clearingUp.run();
        assertThat(books.number("SELECT count(*) FROM request_keys")).as("one has no mark").isEqualTo(3);
        shard.db().sql("UPDATE positions SET counted_up_to = '2026-12-20T00:00:00Z' WHERE partition = 1").update();
        clearingUp.run();
        assertThat(books.number("SELECT count(*) FROM request_keys")).as("counting is 10 days behind on one").isEqualTo(3);
        shard.db().sql("UPDATE positions SET counted_up_to = '2026-12-30T14:00:00Z' WHERE partition = 1").update();
        clearingUp.run();
        assertThat(books.rows("SELECT request_key FROM request_keys")).containsExactly("(less)");
    }

    @Test
    void moreThanOneLotAtOnce() {
        shard.db().sql("INSERT INTO request_keys SELECT 'k' || i, 'a', '2026-12-01T00:00:00Z' FROM generate_series(1, 20001) i").update();
        position(0, "2026-12-30T14:00:00Z");
        position(1, "2026-12-30T14:00:00Z");
        clearingUp.run();
        assertThat(books.number("SELECT count(*) FROM request_keys")).isZero();
    }
}
