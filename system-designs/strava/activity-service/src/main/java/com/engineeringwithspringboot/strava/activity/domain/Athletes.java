package com.engineeringwithspringboot.strava.activity.domain;

import com.engineeringwithspringboot.strava.activity.ActivityProperties;
import com.engineeringwithspringboot.strava.activity.publish.Outbox;
import com.engineeringwithspringboot.strava.activity.shard.Shards;
import java.util.List;
import org.springframework.stereotype.Component;

/** Athletes and their friendships, each on the athlete's own shard. */
@Component
public class Athletes {

    /** One direction of a friendship (contracts/events/friendship.schema.json). */
    public record Friendship(String athleteId, String friendId, boolean friends) {
    }

    private final Shards shards;
    private final Outbox outbox;
    private final String topic;

    Athletes(Shards shards, Outbox outbox, ActivityProperties properties) {
        this.shards = shards;
        this.outbox = outbox;
        this.topic = properties.topics().friendships();
    }

    public void save(String athleteId, String country) {
        shards.ofAthlete(athleteId).db().sql("""
                INSERT INTO athletes (id, country) VALUES (?, ?)
                ON CONFLICT (id) DO UPDATE SET country = excluded.country""").params(athleteId, country).update();
    }

    public String countryOf(String athleteId) {
        return shards.ofAthlete(athleteId).db().sql("SELECT country FROM athletes WHERE id = ?").param(athleteId)
                .query(String.class).optional().orElseThrow(() -> new NotFoundException("no athlete " + athleteId));
    }

    /**
     * Friends are friends both ways: one row on each athlete's shard, each with its event in the same transaction.
     * The two shards can't commit together; the caller repeats the call if it fails halfway, and both writes may be
     * repeated.
     */
    public void befriend(String a, String b) {
        setFriendship(a, b, true);
        setFriendship(b, a, true);
    }

    public void unfriend(String a, String b) {
        setFriendship(a, b, false);
        setFriendship(b, a, false);
    }

    private void setFriendship(String athleteId, String friendId, boolean friends) {
        var shard = shards.ofAthlete(athleteId);
        shard.inTransaction(() -> {
            shard.db().sql(friends
                    ? "INSERT INTO friendships (athlete_id, friend_id) VALUES (?, ?) ON CONFLICT DO NOTHING"
                    : "DELETE FROM friendships WHERE athlete_id = ? AND friend_id = ?")
                    .params(athleteId, friendId).update();
            outbox.add(shard.db(), topic, athleteId + "|" + friendId, new Friendship(athleteId, friendId, friends));
            return null;
        });
    }

    public List<String> friendsOf(String athleteId) {
        return shards.ofAthlete(athleteId).db().sql("SELECT friend_id FROM friendships WHERE athlete_id = ?")
                .param(athleteId).query(String.class).list();
    }

    public boolean maySee(String viewerId, String athleteId) {
        return viewerId.equals(athleteId) || shards.ofAthlete(athleteId).db()
                .sql("SELECT EXISTS (SELECT 1 FROM friendships WHERE athlete_id = ? AND friend_id = ?)")
                .params(athleteId, viewerId).query(Boolean.class).single();
    }
}
