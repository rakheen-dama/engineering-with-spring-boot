package com.engineeringwithspringboot.strava.activity.feed;

import com.engineeringwithspringboot.strava.activity.shard.Shards;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Episode 3's fix: "what comes after this one". The cursor is the last activity seen, (ended_at, id), and the next
 * page starts right after it in the index, whatever was added above.
 */
public class KeysetFeed extends Feed {

    private record Position(Instant endedAt, UUID id) {

        static final Position START = new Position(Instant.parse("9999-12-31T00:00:00Z"), new UUID(-1, -1));

        static Position of(String cursor) {
            if (cursor == null) {
                return START;
            }
            var parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|");
            if (parts.length != 2) {
                throw new IllegalArgumentException("not a cursor");
            }
            return new Position(Instant.parse(parts[0]), UUID.fromString(parts[1]));
        }

        String cursor() {
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString((endedAt + "|" + id).getBytes(StandardCharsets.UTF_8));
        }
    }

    public KeysetFeed(Shards shards) {
        super(shards);
    }

    @Override
    public Page page(Collection<String> athletes, String cursor, int size) {
        var after = Position.of(cursor);
        var perShard = new ArrayList<List<Entry>>();
        shards.holdingActivitiesOf(athletes).forEach((index, some) -> perShard.add(shards.all().get(index).db().sql("""
                SELECT a.* FROM unnest(?::text[]) f(id) CROSS JOIN LATERAL (
                    SELECT id, athlete_id, type, ended_at, distance_m, moving_s FROM activities
                    WHERE athlete_id = f.id AND state = 'COMPLETE' AND (ended_at, id) < (?, ?)
                    ORDER BY ended_at DESC, id DESC LIMIT ?) a
                ORDER BY ended_at DESC, id DESC LIMIT ?""")
                .params(some.toArray(String[]::new), Timestamp.from(after.endedAt), after.id, size + 1, size + 1)
                .query(Feed::map).list()));
        var rows = merge(perShard);
        var page = rows.stream().limit(size).toList();
        var last = page.isEmpty() ? null : page.getLast();
        return new Page(page, rows.size() > size ? new Position(last.endedAt(), last.activityId()).cursor() : null);
    }
}
