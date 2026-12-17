package com.engineeringwithspringboot.topk.counter.store;

import com.engineeringwithspringboot.topk.counter.consume.Deltas;
import com.engineeringwithspringboot.topk.counter.window.Bounds;
import com.engineeringwithspringboot.topk.counter.window.Buckets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 9: a running count per video for [P - 60 min, P), where P (the slide position) is a minute boundary kept in
 * the database. A flush adds its minute rows and, for minutes inside the window, the same views to the running
 * count. Moving P forward adds the minutes that enter and subtracts the ones that leave: two minutes of rows read,
 * not sixty. Both lock the slide row first, so they never interleave, and the running count always equals the sum
 * of the window's minute rows. A late view for a minute that already left the window changes only its minute row.
 */
public final class RunningSum implements RollingHour {

    private static final Duration HOUR = Duration.ofHours(1);

    @Override
    public int write(JdbcClient db, Deltas deltas) {
        var position = lockPosition(db);
        int rows = Upserts.add(db, "views_by_minute", "minute", deltas.by(Buckets::minute));
        if (position != null) {
            var inWindow = new HashMap<String, Long>();
            deltas.byMinute().forEach((key, n) -> {
                if (!key.minute().isBefore(position.minus(HOUR)) && key.minute().isBefore(position)) {
                    inWindow.merge(key.videoId(), n, Long::sum);
                }
            });
            rows += Upserts.addByVideo(db, "views_last_hour", inWindow);
        }
        return rows;
    }

    @Override
    public void prepare(JdbcClient db, Instant now) {
        var target = Buckets.minute(now);
        var position = lockPosition(db);
        if (position != null && !target.isAfter(position)) {
            return;
        }
        if (position == null || !target.isBefore(position.plus(HOUR))) {
            db.sql("DELETE FROM views_last_hour").update();       // nothing of the old window remains: start over
            db.sql("""
                    INSERT INTO views_last_hour (video_id, views)
                    SELECT video_id, sum(views) FROM views_by_minute WHERE minute >= ? AND minute < ?
                    GROUP BY video_id""").params(at(target.minus(HOUR)), at(target)).update();
        } else {
            var deltas = new HashMap<String, Long>();
            for (var r : slide(position, target).ranked(db)) {
                deltas.put(r.videoId(), r.views());
            }
            Upserts.addByVideo(db, "views_last_hour", deltas);
            db.sql("DELETE FROM views_last_hour WHERE views = 0").update();
        }
        db.sql("UPDATE slide SET position = ?").params(at(target)).update();
        // Minute rows older than any window that may still read them: TimescaleDB drops whole hour chunks.
        db.sql("SELECT count(*) FROM drop_chunks('views_by_minute', older_than => ?)")
                .params(at(target.minus(HOUR.multipliedBy(3)))).query(Long.class).single();
    }

    /** What moving the window from {@code from} to {@code to} adds per video: entering minutes minus leaving ones. */
    private static Query slide(Instant from, Instant to) {
        return Query.of("""
                SELECT video_id, sum(CASE WHEN minute >= ? THEN views ELSE -views END) AS views
                FROM views_by_minute
                WHERE (minute >= ? AND minute < ?) OR (minute >= ? AND minute < ?)
                GROUP BY video_id""",
                at(from), at(from), at(to), at(from.minus(HOUR)), at(to.minus(HOUR)));
    }

    /**
     * The running count holds whatever window the slide is at, so check it is the one asked for: the slide row is
     * locked by this transaction's prepare, and only another instance with a later clock could have moved it further.
     */
    @Override
    public List<com.engineeringwithspringboot.topk.counter.window.Ranked> read(JdbcClient db, Bounds rolling,
                                                                             int k) {
        var position = lockPosition(db);
        if (!rolling.end().equals(position)) {
            throw new IllegalStateException("the rolling hour is at " + position + ", not " + rolling.end());
        }
        return top(rolling, k).ranked(db);
    }

    @Override
    public Query top(Bounds rolling, int k) {
        return Query.of("SELECT video_id, views FROM views_last_hour ORDER BY views DESC, video_id LIMIT ?", k);
    }

    /** A refresh one minute on: the slide, then the top K. */
    @Override
    public List<Query> reads(Bounds rolling, int k) {
        return List.of(slide(rolling.end().minus(Duration.ofMinutes(1)), rolling.end()), top(rolling, k));
    }

    private static Instant lockPosition(JdbcClient db) {
        var position = db.sql("SELECT position FROM slide FOR UPDATE")
                .query((rs, i) -> rs.getObject(1, OffsetDateTime.class)).list().getFirst();   // null before the first slide
        return position == null ? null : position.toInstant();
    }

    private static OffsetDateTime at(Instant t) {
        return OffsetDateTime.ofInstant(t, ZoneOffset.UTC);
    }
}
