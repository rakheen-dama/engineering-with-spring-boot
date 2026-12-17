package com.engineeringwithspringboot.topk.counter.store;

import com.engineeringwithspringboot.topk.counter.consume.Deltas;
import com.engineeringwithspringboot.topk.counter.window.Bounds;
import com.engineeringwithspringboot.topk.counter.window.Buckets;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * ❌ Episode 9: one row per (video, minute) in a hypertable, and the last 60 minutes summed at every read. The right
 * answer, at the price of reading every (video, minute) row of the hour, every refresh.
 */
public final class MinuteSum implements RollingHour {

    @Override
    public int write(JdbcClient db, Deltas deltas) {
        return Upserts.add(db, "views_by_minute", "minute", deltas.by(Buckets::minute));
    }

    @Override
    public Query top(Bounds rolling, int k) {
        return Query.of("""
                SELECT video_id, sum(views) AS views FROM views_by_minute
                WHERE minute >= ? AND minute < ?
                GROUP BY video_id ORDER BY views DESC, video_id LIMIT ?""",
                rolling.startParam(), rolling.endParam(), k);
    }
}
