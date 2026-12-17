package com.engineeringwithspringboot.topk.counter.store;

import com.engineeringwithspringboot.topk.counter.consume.Deltas;
import com.engineeringwithspringboot.topk.counter.window.Bounds;
import com.engineeringwithspringboot.topk.counter.window.Buckets;
import com.engineeringwithspringboot.topk.counter.window.Window;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * ❌ Episode 8: one row per (video, hour), as in the source's first windowed design, and every window summed from
 * them at read time. Cheap to write; a month's top K reads every (video, hour) row of the month, sums them per video
 * and sorts: no index can hand back the K largest sums.
 */
public final class HourRows implements WindowLayout {

    @Override
    public int write(JdbcClient db, Deltas deltas) {
        return Upserts.add(db, "views_by_hour", "hour", deltas.by(Buckets::hour));
    }

    @Override
    public Query top(Window window, Bounds bounds, int k) {
        if (window == Window.ALL_TIME) {
            return Query.of("""
                    SELECT video_id, sum(views) AS views FROM views_by_hour
                    GROUP BY video_id ORDER BY views DESC, video_id LIMIT ?""", k);
        }
        return Query.of("""
                SELECT video_id, sum(views) AS views FROM views_by_hour
                WHERE hour >= ? AND hour < ?
                GROUP BY video_id ORDER BY views DESC, video_id LIMIT ?""",
                bounds.startParam(), bounds.endParam(), k);
    }
}
