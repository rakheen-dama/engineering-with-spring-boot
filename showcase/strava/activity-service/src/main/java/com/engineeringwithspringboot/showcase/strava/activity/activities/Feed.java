package com.engineeringwithspringboot.showcase.strava.activity.activities;

import com.engineeringwithspringboot.showcase.strava.activity.people.Athlete;
import com.engineeringwithspringboot.showcase.strava.activity.people.Friendships;
import com.engineeringwithspringboot.showcase.strava.activity.people.People;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shard;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shards;
import com.engineeringwithspringboot.showcase.strava.activity.support.Fact;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Saved activities, newest first, a page at a time. Friends are spread over the shards, so each that holds some of them is
 * asked once, all at the same time, for its newest after the cursor, and their answers are merged. In a shard a few entries per
 * athlete are read from the index, not every activity of every friend to sort them.
 */
@Component
class Feed {

    record Page(List<ActivityCard> items, String nextCursor, List<Fact> facts) {
    }

    /** A few of each athlete from the index, and the newest of those. */
    static final String NEWEST = """
            SELECT a.* FROM unnest(:ids::text[]) AS of(athlete_id) CROSS JOIN LATERAL (
                SELECT id, athlete_id, type, started_at, ended_at, distance_m, moving_s, elapsed_s, points, outline
                FROM activities
                WHERE athlete_id = of.athlete_id AND state = 'COMPLETE' AND (ended_at, id, athlete_id) < (:at, :id, :athlete)
                ORDER BY ended_at DESC, id DESC LIMIT :limit) a
            ORDER BY ended_at DESC, id DESC, athlete_id DESC LIMIT :limit""";

    private record Part(int athletes, List<ActivityCard> newest) {
    }

    private final Shards shards;
    private final Friendships friendships;
    private final ActivityTable table;

    Feed(Shards shards, Friendships friendships, ActivityTable table) {
        this.shards = shards;
        this.friendships = friendships;
        this.table = table;
    }

    Page ofMe(Athlete me, String cursor, int limit) {
        var after = Cursor.read(cursor);
        var shard = shards.of(me.athleteId());
        return page(newest(shard.db(), List.of(me), after, limit), limit,
                new Fact("shards-asked", "your own, on 1 of " + shards.all().size() + " shards"));
    }

    Page ofFriends(Athlete me, String cursor, int limit) {
        var after = Cursor.read(cursor);
        var holding = shards.holding(friendships.acceptedBy(me.athleteId()));
        var parts = shards.ask(holding.keySet(), shard -> part(shard, me, holding.get(shard), after, limit));
        int friends = parts.stream().mapToInt(Part::athletes).sum();
        long asked = parts.stream().filter(part -> part.athletes() > 0).count();
        return page(parts.stream().flatMap(part -> part.newest().stream()).sorted(Cursor.NEWEST_FIRST).toList(), limit,
                new Fact("shards-asked", "%s on %d of %d shards".formatted(Fact.count(friends, "friend"), asked, shards.all().size())));
    }

    /** From one more than fit: the extra one only says that there is another page. */
    private static Page page(List<ActivityCard> newest, int limit, Fact fact) {
        if (newest.size() <= limit) {
            return new Page(newest, null, List.of(fact));
        }
        var items = List.copyOf(newest.subList(0, limit));
        return new Page(items, Cursor.after(items.getLast()), List.of(fact));
    }

    /** {@code some}: whom I say yes about. Friends are those of them who say so too. */
    private Part part(Shard shard, Athlete me, List<String> some, Cursor after, int limit) {
        return shard.inTransaction(() -> {
            var friends = shard.db().sql("""
                    SELECT a.id, a.name, a.country FROM athletes a JOIN friendships f ON f.athlete_id = a.id
                    WHERE a.id = ANY(?) AND f.friend_id = ? AND f.accepted""")
                    .params(some.toArray(String[]::new), me.athleteId()).query(People::map).list();
            return new Part(friends.size(), newest(shard.db(), friends, after, limit));
        });
    }

    private List<ActivityCard> newest(JdbcClient db, List<Athlete> athletes, Cursor after, int limit) {
        var byId = athletes.stream().collect(Collectors.toMap(Athlete::athleteId, Function.identity()));
        return db.sql(NEWEST)
                .param("ids", byId.keySet().toArray(String[]::new)).param("at", Timestamp.from(after.endedAt()))
                .param("id", after.id()).param("athlete", after.athleteId()).param("limit", limit + 1)
                .query((row, n) -> card(row, byId)).list();
    }

    private ActivityCard card(ResultSet row, Map<String, Athlete> athletes) throws SQLException {
        var figures = ActivityTable.figures(row);
        return new ActivityCard(row.getObject("id", UUID.class), athletes.get(row.getString("athlete_id")),
                ActivityType.valueOf(row.getString("type")), row.getTimestamp("started_at").toInstant(),
                row.getTimestamp("ended_at").toInstant(), figures.distanceMeters(), figures.movingSeconds(),
                figures.elapsedSeconds(), row.getInt("points"), table.outline(row));
    }
}
