package com.engineeringwithspringboot.showcase.strava.activity.routes;

import com.engineeringwithspringboot.showcase.strava.activity.shards.Shard;
import com.engineeringwithspringboot.showcase.strava.activity.support.DatabaseErrors;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The routes in Postgres: a row each, in the partition of the month it was started, {@code routes_<yyyy>_<mm>}. */
public final class RouteTable {

    private static final String NO_PARTITION = "23514";

    private RouteTable() {
    }

    /** The month of a start, in UTC, as its first day. */
    public static LocalDate monthOf(Instant start) {
        return LocalDate.ofInstant(start, ZoneOffset.UTC).withDayOfMonth(1);
    }

    static String partition(LocalDate month) {
        return "routes_%04d_%02d".formatted(month.getYear(), month.getMonthValue());
    }

    /**
     * Makes a month's partition if it isn't there. That locks the whole table for a moment, so it looks first, and not in the
     * transaction that saves: it would keep the lock until its end.
     */
    public static void prepare(Shard shard, LocalDate month) {
        if (shard.db().sql("SELECT to_regclass(?) IS NOT NULL").param(partition(month)).query(Boolean.class).single()) {
            return;
        }
        shard.inTransaction(() -> {
            shard.lock("routes-partitions");
            return shard.db().sql("CREATE TABLE IF NOT EXISTS %s PARTITION OF routes FOR VALUES FROM ('%s') TO ('%s')"
                    .formatted(partition(month), month, month.plusMonths(1))).update();
        });
    }

    /** The month was archived, and its partition dropped, between {@link #prepare} and {@link #write}. */
    public static boolean partitionIsGone(DataIntegrityViolationException e) {
        return DatabaseErrors.sqlState(e).equals(NO_PARTITION);
    }

    public static void write(JdbcClient db, LocalDate month, String athleteId, UUID activityId, byte[] route) {
        db.sql("INSERT INTO routes (month, athlete_id, activity_id, data) VALUES (?, ?, ?, ?)")
                .params(month, athleteId, activityId, route).update();
    }

    public static Optional<byte[]> read(JdbcClient db, LocalDate month, String athleteId, UUID activityId) {
        return db.sql("SELECT data FROM routes WHERE month = ? AND athlete_id = ? AND activity_id = ?")
                .params(month, athleteId, activityId).query(byte[].class).optional();
    }

    public static void delete(JdbcClient db, LocalDate month, String athleteId, UUID activityId) {
        db.sql("DELETE FROM routes WHERE month = ? AND athlete_id = ? AND activity_id = ?")
                .params(month, athleteId, activityId).update();
    }

    /** The months that have a partition, oldest first. */
    public static List<LocalDate> months(JdbcClient db) {
        return db.sql("""
                SELECT to_date(substr(c.relname, 8), 'YYYY_MM') FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid
                WHERE i.inhparent = 'routes'::regclass ORDER BY 1""").query(LocalDate.class).list();
    }

    /** Within a transaction that has locked the table. */
    public static void drop(JdbcClient db, LocalDate month) {
        db.sql("DROP TABLE IF EXISTS " + partition(month)).update();
    }
}
