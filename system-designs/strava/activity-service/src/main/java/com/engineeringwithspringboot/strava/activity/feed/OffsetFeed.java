package com.engineeringwithspringboot.strava.activity.feed;

import com.engineeringwithspringboot.strava.activity.shard.Shards;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Episode 3's ❌ option: "skip the first n". A friend's new run pushes every activity down by one, so the next page
 * repeats the last activity of this one. And the skipped rows are still read, from every shard.
 */
public class OffsetFeed extends Feed {

    public OffsetFeed(Shards shards) {
        super(shards);
    }

    @Override
    public Page page(Collection<String> athletes, String cursor, int size) {
        int offset = cursor == null ? 0 : Integer.parseInt(cursor);
        var perShard = new ArrayList<List<Entry>>();
        shards.holdingActivitiesOf(athletes).forEach((index, some) -> perShard.add(shards.all().get(index).db().sql("""
                SELECT a.* FROM unnest(?::text[]) f(id) CROSS JOIN LATERAL (
                    SELECT id, athlete_id, type, ended_at, distance_m, moving_s FROM activities
                    WHERE athlete_id = f.id AND state = 'COMPLETE'
                    ORDER BY ended_at DESC, id DESC LIMIT ?) a
                ORDER BY ended_at DESC, id DESC LIMIT ?""")
                .params(some.toArray(String[]::new), offset + size + 1, offset + size + 1).query(Feed::map).list()));
        var rows = merge(perShard);
        var page = rows.stream().skip(offset).limit(size).toList();
        return new Page(page, rows.size() > offset + size ? String.valueOf(offset + size) : null);
    }
}
