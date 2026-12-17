package com.engineeringwithspringboot.topk.counter.store;

import com.engineeringwithspringboot.topk.counter.consume.Deltas;
import com.engineeringwithspringboot.topk.counter.window.Bounds;
import com.engineeringwithspringboot.topk.counter.window.Buckets;
import com.engineeringwithspringboot.topk.counter.window.Window;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 8: a table per window grain (hour, day, month, all time), each added to in the same transaction as the
 * flush, and each indexed by (bucket, views DESC, video_id). A window's top K is then an index read of K rows. The
 * cost moves to the writes: four rows per (video, minute) batch instead of one.
 */
public final class Rollups implements WindowLayout {

    @Override
    public int write(JdbcClient db, Deltas deltas) {
        return Upserts.add(db, "views_by_hour", "hour", deltas.by(Buckets::hour))
                + Upserts.add(db, "views_by_day", "day", deltas.by(Buckets::day))
                + Upserts.add(db, "views_by_month", "month", deltas.by(Buckets::month))
                + Totals.write(db, deltas);
    }

    @Override
    public Query top(Window window, Bounds bounds, int k) {
        return switch (window) {
            case HOUR -> bucket("views_by_hour", "hour", bounds.startParam(), k);
            case DAY -> bucket("views_by_day", "day", bounds.startParam(), k);
            case MONTH -> bucket("views_by_month", "month", bounds.startParam(), k);
            case ALL_TIME -> Totals.top(k);
            case ROLLING_HOUR -> throw new IllegalArgumentException("the rolling hour is RollingHour's");
        };
    }

    static Query bucket(String table, String column, Object start, int k) {
        return Query.of("SELECT video_id, views FROM %s WHERE %s = ? ORDER BY views DESC, video_id LIMIT ?"
                .formatted(table, column), start, k);
    }

    /** All time: one row per video, indexed by views. */
    static final class Totals {

        static int write(JdbcClient db, Deltas deltas) {
            var byVideo = new java.util.HashMap<String, Long>();
            deltas.by(t -> Instant.EPOCH).forEach((b, n) -> byVideo.put(b.videoId(), n));
            return Upserts.addByVideo(db, "views_total", byVideo);
        }

        static Query top(int k) {
            return Query.of("SELECT video_id, views FROM views_total ORDER BY views DESC, video_id LIMIT ?", k);
        }
    }
}
