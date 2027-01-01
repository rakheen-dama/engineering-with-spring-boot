package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import java.time.Instant;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Adds loans to the counts, a statement per table, inside {@link com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard#write}.
 * All of them answer how many rows they wrote: one per title and stretch of time, however many loans it sums.
 */
public final class Additions {

    /** A title in one minute, hour, day or month. */
    public record Cell(String titleId, Instant start) {
    }

    /** All titles together in one stretch of time. */
    public record Total(Kind kind, Instant start) {
    }

    /** @param cameInLater those of them that were handed in after the end of it */
    public record Sum(long loans, long cameInLater) {

        public Sum plus(Sum other) {
            return new Sum(loans + other.loans, cameInLater + other.cameInLater);
        }
    }

    private Additions() {
    }

    /** To {@code loans_by_minute}, {@code _hour}, {@code _day} or {@code _month}. */
    public static int cells(JdbcClient db, Kind kind, Map<Cell, Long> loans) {
        if (loans.isEmpty()) {
            return 0;
        }
        int i = 0;
        var titles = new String[loans.size()];
        var starts = new String[loans.size()];
        var counts = new Long[loans.size()];
        for (var entry : loans.entrySet()) {
            titles[i] = entry.getKey().titleId();
            starts[i] = entry.getKey().start().toString();
            counts[i++] = entry.getValue();
        }
        return db.sql("""
                INSERT INTO %1$s (title_id, %2$s, loans) SELECT * FROM unnest(?::text[], ?::timestamptz[], ?::bigint[])
                ON CONFLICT (title_id, %2$s) DO UPDATE SET loans = %1$s.loans + excluded.loans""".formatted(kind.table(), kind.text()))
                .params(titles, starts, counts).update();
    }

    /** To {@code loans_ever}. */
    public static int ever(JdbcClient db, Map<String, Long> loans) {
        return byTitle(db, "loans_ever", loans);
    }

    /** To {@code loans_last_hour}. */
    public static int lastHour(JdbcClient db, Map<String, Long> loans) {
        return byTitle(db, "loans_last_hour", loans);
    }

    private static int byTitle(JdbcClient db, String table, Map<String, Long> loans) {
        if (loans.isEmpty()) {
            return 0;
        }
        return db.sql("""
                INSERT INTO %1$s (title_id, loans) SELECT * FROM unnest(?::text[], ?::bigint[])
                ON CONFLICT (title_id) DO UPDATE SET loans = %1$s.loans + excluded.loans""".formatted(table))
                .params(loans.keySet().toArray(String[]::new), loans.values().toArray(Long[]::new)).update();
    }

    /** To {@code window_totals}. */
    public static int totals(JdbcClient db, Map<Total, Sum> sums) {
        if (sums.isEmpty()) {
            return 0;
        }
        int i = 0;
        var kinds = new String[sums.size()];
        var starts = new String[sums.size()];
        var loans = new Long[sums.size()];
        var later = new Long[sums.size()];
        for (var entry : sums.entrySet()) {
            kinds[i] = entry.getKey().kind().text();
            starts[i] = entry.getKey().start().toString();
            loans[i] = entry.getValue().loans();
            later[i++] = entry.getValue().cameInLater();
        }
        return db.sql("""
                INSERT INTO window_totals (kind, start, loans, came_in_later)
                SELECT * FROM unnest(?::text[], ?::timestamptz[], ?::bigint[], ?::bigint[])
                ON CONFLICT (kind, start) DO UPDATE SET loans = window_totals.loans + excluded.loans,
                    came_in_later = window_totals.came_in_later + excluded.came_in_later""")
                .params(kinds, starts, loans, later).update();
    }
}
