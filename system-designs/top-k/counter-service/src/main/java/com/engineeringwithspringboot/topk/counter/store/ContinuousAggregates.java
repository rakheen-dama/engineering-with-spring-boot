package com.engineeringwithspringboot.topk.counter.store;

import com.engineeringwithspringboot.topk.counter.consume.Deltas;
import com.engineeringwithspringboot.topk.counter.window.Bounds;
import com.engineeringwithspringboot.topk.counter.window.Buckets;
import com.engineeringwithspringboot.topk.counter.window.Window;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 8b: the hour rows are a TimescaleDB hypertable, and the database keeps the day and month rollups itself:
 * continuous aggregates (V2), day from hours and month from days, each indexed like episode 8's tables. Writes add
 * only hour and all-time rows; before a read, a refresh recomputes just the buckets whose hours changed since the
 * last one (TimescaleDB logs which ranges were written).
 */
public final class ContinuousAggregates implements WindowLayout {

    @Override
    public int write(JdbcClient db, Deltas deltas) {
        return Upserts.add(db, "views_by_hour", "hour", deltas.by(Buckets::hour)) + Rollups.Totals.write(db, deltas);
    }

    @Override
    public void prepare(JdbcClient db, Instant now) {
        var from = Buckets.month(now).atZone(ZoneOffset.UTC).minusMonths(1).toInstant();
        refresh(db, "cagg_views_by_day", from, Buckets.day(now).plus(Duration.ofDays(1)));
        refresh(db, "cagg_views_by_month", from, Buckets.month(now).atZone(ZoneOffset.UTC).plusMonths(1).toInstant());
    }

    /** CALL can't take bind parameters through JDBC here, and can't run in a transaction: autocommit, literals. */
    private static void refresh(JdbcClient db, String view, Instant from, Instant to) {
        db.sql("CALL refresh_continuous_aggregate('%s', '%s'::timestamptz, '%s'::timestamptz)"
                .formatted(view, from, to)).update();
    }

    @Override
    public Query top(Window window, Bounds bounds, int k) {
        return switch (window) {
            case HOUR -> Rollups.bucket("views_by_hour", "hour", bounds.startParam(), k);
            case DAY -> Rollups.bucket("cagg_views_by_day", "day", bounds.startParam(), k);
            case MONTH -> Rollups.bucket("cagg_views_by_month", "month", bounds.startParam(), k);
            case ALL_TIME -> Rollups.Totals.top(k);
            case ROLLING_HOUR -> throw new IllegalArgumentException("the rolling hour is RollingHour's");
        };
    }
}
