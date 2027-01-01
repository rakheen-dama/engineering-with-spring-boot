package com.engineeringwithspringboot.showcase.topk.loancounter.shards;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.loancounter.support.Databases;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.TestClock;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/** What the migrations make, read from the catalogue. */
class SchemaTest {

    private static Shards shards;
    private static JdbcClient db;

    @BeforeAll
    static void migrate() {
        shards = Databases.fresh(1, new TestClock("2026-12-30T14:07:42Z"));
        db = shards.of(0).db();
    }

    @AfterAll
    static void close() {
        shards.destroy();
    }

    /** Gap 17: whatever the image's own order of text is. */
    @Test
    void titleIdsCompareAsBytes() {
        var collations = db.sql("""
                SELECT c.relname || ' ' || coalesce(l.collname, '-') FROM pg_attribute a
                JOIN pg_class c ON c.oid = a.attrelid AND c.relkind = 'r' AND c.relnamespace = 'public'::regnamespace
                LEFT JOIN pg_collation l ON l.oid = a.attcollation
                WHERE a.attname = 'title_id'""").query(String.class).list();
        assertThat(collations).containsExactlyInAnyOrder(Stream.of("loans_by_minute", "loans_last_hour", "loans_by_hour", "loans_by_day",
                "loans_by_month", "loans_ever").map(table -> table + " C").toArray(String[]::new));
    }

    @Test
    void everyListHasItsIndexAndNoOtherThatStartsWithTheTime() {
        var indexes = db.sql("""
                SELECT tablename || ' ' || regexp_replace(indexdef, '^.* USING btree ', '') FROM pg_indexes
                WHERE schemaname = 'public' AND tablename LIKE 'loans%' ORDER BY 1""").query(String.class).list();
        assertThat(indexes).containsExactlyInAnyOrder(
                "loans_by_minute (title_id, minute)", "loans_by_minute (minute, loans DESC, title_id)",
                "loans_by_hour (title_id, hour)", "loans_by_hour (hour, loans DESC, title_id)",
                "loans_by_day (title_id, day)", "loans_by_day (day, loans DESC, title_id)",
                "loans_by_month (title_id, month)", "loans_by_month (month, loans DESC, title_id)",
                "loans_ever (title_id)", "loans_ever (loans DESC, title_id)",
                "loans_last_hour (title_id)", "loans_last_hour (loans DESC, title_id)");
    }

    @Test
    void minutesAndHoursLeaveAsChunks() {
        assertThat(db.sql("""
                SELECT hypertable_name || ' ' || column_name || ' ' || time_interval FROM timescaledb_information.dimensions""")
                .query(String.class).list())
                .containsExactlyInAnyOrder("loans_by_minute minute 01:00:00", "loans_by_hour hour 7 days");
        assertThat(db.sql("SELECT count(*) FROM timescaledb_information.jobs WHERE hypertable_name IS NOT NULL").query(Long.class).single())
                .as("background jobs on them").isZero();
    }
}
