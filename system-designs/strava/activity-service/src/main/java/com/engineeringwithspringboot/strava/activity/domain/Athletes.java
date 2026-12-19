package com.engineeringwithspringboot.strava.activity.domain;

import com.engineeringwithspringboot.strava.activity.ActivityProperties;
import com.engineeringwithspringboot.strava.activity.publish.Outbox;
import com.engineeringwithspringboot.strava.activity.shard.Shards;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Athletes, and whom each lets see their activities: both on the athlete's own shard. */
@Component
public class Athletes {

    /** Whether {@code athleteId} lets {@code friendId} see their activities (contracts/events/friendship.schema.json). */
    public record Friendship(String athleteId, String friendId, boolean accepted) {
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
     * {@code athleteId} lets {@code friendId} see their activities, or stops letting them. Two athletes are friends once
     * each has said so: nobody can do it for the other. One row and one event, on the athlete's own shard.
     */
    public void accept(String athleteId, String friendId, boolean accepted) {
        var shard = shards.ofAthlete(athleteId);
        shard.inTransaction(() -> {
            // One change of a pair at a time, so that the last event says what the table says.
            shard.db().sql("SELECT pg_advisory_xact_lock(hashtext(?))").param("friendship|" + athleteId + "|" + friendId)
                    .query((rs, n) -> 0).single();
            shard.db().sql(accepted
                    ? "INSERT INTO friendships (athlete_id, friend_id) VALUES (?, ?) ON CONFLICT DO NOTHING"
                    : "DELETE FROM friendships WHERE athlete_id = ? AND friend_id = ?")
                    .params(athleteId, friendId).update();
            outbox.add(shard.db(), topic, athleteId + "|" + friendId, new Friendship(athleteId, friendId, accepted));
            return null;
        });
    }

    /** Those the athlete accepted who accepted the athlete too. The second half is on the others' shards. */
    public List<String> friendsOf(String athleteId) {
        var accepted = shards.ofAthlete(athleteId).db().sql("SELECT friend_id FROM friendships WHERE athlete_id = ?")
                .param(athleteId).query(String.class).list();
        return accepted.stream().collect(Collectors.groupingBy(shards::ofAthlete)).entrySet().stream()
                .flatMap(others -> others.getKey().db()
                        .sql("SELECT athlete_id FROM friendships WHERE athlete_id = ANY(?) AND friend_id = ?")
                        .params(others.getValue().toArray(String[]::new), athleteId).query(String.class).list().stream())
                .toList();
    }

    /** Their own activities, and those of athletes who accepted them. */
    public boolean maySee(String viewerId, String athleteId) {
        return viewerId.equals(athleteId) || shards.ofAthlete(athleteId).db()
                .sql("SELECT EXISTS (SELECT 1 FROM friendships WHERE athlete_id = ? AND friend_id = ?)")
                .params(athleteId, viewerId).query(Boolean.class).single();
    }
}
