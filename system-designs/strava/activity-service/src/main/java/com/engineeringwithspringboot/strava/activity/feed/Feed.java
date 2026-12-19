package com.engineeringwithspringboot.strava.activity.feed;

import com.engineeringwithspringboot.strava.activity.domain.ActivityType;
import com.engineeringwithspringboot.strava.activity.shard.Shards;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.LongAdder;

/**
 * Episode 3: athletes' finished activities, newest first, a page at a time. The athletes' activities are spread over
 * shards (episode 7), so a page asks each shard that holds some of them for its newest, and merges.
 *
 * <p>In a shard, {@code CROSS JOIN LATERAL} reads a few entries per athlete from the index (athlete_id, ended_at
 * DESC, id DESC), instead of every activity of every friend to sort them.
 */
public abstract class Feed {

    public record Entry(UUID activityId, String athleteId, ActivityType type, Instant endedAt, int distanceMeters,
                        int movingSeconds) {
    }

    /** {@code next}: what to ask for the next page with; null on the last one. */
    public record Page(List<Entry> activities, String next) {
    }

    static final Comparator<Entry> NEWEST_FIRST =
            Comparator.comparing(Entry::endedAt).thenComparing(e -> e.activityId().toString()).reversed();

    final Shards shards;
    private final LongAdder rowsRead = new LongAdder();

    Feed(Shards shards) {
        this.shards = shards;
    }

    public abstract Page page(Collection<String> athletes, String cursor, int size);

    /** Rows the shards returned for every page so far: what the contract compares with the rows shown. */
    public long rowsRead() {
        return rowsRead.sum();
    }

    List<Entry> merge(List<List<Entry>> perShard) {
        var all = new ArrayList<Entry>();
        perShard.forEach(all::addAll);
        rowsRead.add(all.size());
        all.sort(NEWEST_FIRST);
        return all;
    }

    static Entry map(ResultSet rs, int row) throws SQLException {
        return new Entry(rs.getObject("id", UUID.class), rs.getString("athlete_id"),
                ActivityType.valueOf(rs.getString("type")), rs.getTimestamp("ended_at").toInstant(),
                rs.getInt("distance_m"), rs.getInt("moving_s"));
    }
}
