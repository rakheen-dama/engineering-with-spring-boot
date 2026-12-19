package com.engineeringwithspringboot.strava.activity.route;

import com.engineeringwithspringboot.strava.activity.domain.Activity;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The monthly partitions of {@code routes}, named {@code routes_yyyy_mm}. */
public final class Partitions {

    private Partitions() {
    }

    public static LocalDate monthOf(Activity activity) {
        return activity.startedAt().atZone(ZoneOffset.UTC).toLocalDate().withDayOfMonth(1);
    }

    public static String name(LocalDate month) {
        return "routes_%04d_%02d".formatted(month.getYear(), month.getMonthValue());
    }

    /**
     * Creates a month's partition if it isn't there. Creating one locks the whole table for a moment, so it looks
     * first, and only a month's first route pays for it. An advisory lock keeps two first routes from colliding.
     */
    public static void ensure(JdbcClient db, LocalDate month) {
        if (exists(db, month)) {
            return;
        }
        db.sql("""
                DO $$ BEGIN
                  PERFORM pg_advisory_xact_lock(hashtext('routes-partitions'));
                  CREATE TABLE IF NOT EXISTS %s PARTITION OF routes FOR VALUES FROM ('%s') TO ('%s');
                END $$""".formatted(name(month), month, month.plusMonths(1))).update();
    }

    public static boolean exists(JdbcClient db, LocalDate month) {
        return db.sql("SELECT to_regclass(?) IS NOT NULL").param(name(month)).query(Boolean.class).single();
    }

    /** The months that have a partition, oldest first. */
    public static List<LocalDate> months(JdbcClient db) {
        return db.sql("""
                SELECT to_date(substr(c.relname, 8), 'YYYY_MM') FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid
                WHERE i.inhparent = 'routes'::regclass ORDER BY 1""").query(LocalDate.class).list();
    }
}
