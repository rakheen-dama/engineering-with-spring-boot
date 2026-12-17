package com.engineeringwithspringboot.topk.counter.store;

import com.engineeringwithspringboot.topk.counter.consume.Deltas.Bucketed;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Adds counts to a table in one statement: {@code INSERT ... SELECT FROM unnest(...) ON CONFLICT DO UPDATE}. One row
 * written per distinct (video, bucket) in the batch, however many views it sums.
 */
final class Upserts {

    private Upserts() {
    }

    /** Into a table keyed by (video_id, {@code bucket}); returns the rows written. */
    static int add(JdbcClient db, String table, String bucket, Map<Bucketed, Long> rows) {
        if (rows.isEmpty()) {
            return 0;
        }
        var buckets = new String[rows.size()];
        var videos = new String[rows.size()];
        var views = new Long[rows.size()];
        int i = 0;
        for (var e : rows.entrySet()) {
            buckets[i] = e.getKey().bucket().toString();
            videos[i] = e.getKey().videoId();
            views[i++] = e.getValue();
        }
        return db.sql("""
                INSERT INTO %1$s (%2$s, video_id, views)
                SELECT * FROM unnest(?::timestamptz[], ?::text[], ?::bigint[])
                ON CONFLICT (video_id, %2$s) DO UPDATE SET views = %1$s.views + excluded.views
                """.formatted(table, bucket)).params(buckets, videos, views).update();
    }

    /** Into a table keyed by video_id alone (all time, the rolling hour); returns the rows written. */
    static int addByVideo(JdbcClient db, String table, Map<String, Long> rows) {
        if (rows.isEmpty()) {
            return 0;
        }
        var videos = rows.keySet().toArray(String[]::new);
        var views = rows.values().toArray(Long[]::new);
        return db.sql("""
                INSERT INTO %1$s (video_id, views)
                SELECT * FROM unnest(?::text[], ?::bigint[])
                ON CONFLICT (video_id) DO UPDATE SET views = %1$s.views + excluded.views
                """.formatted(table)).params(videos, views).update();
    }
}
