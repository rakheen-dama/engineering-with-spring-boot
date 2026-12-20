package com.engineeringwithspringboot.showcase.strava.activity.people;

import static java.util.Comparator.comparing;

import com.engineeringwithspringboot.showcase.strava.activity.ActivityProperties;
import com.engineeringwithspringboot.showcase.strava.activity.events.Outbox;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shards;
import com.engineeringwithspringboot.showcase.strava.activity.support.InvalidInput;
import com.engineeringwithspringboot.showcase.strava.activity.support.NotFound;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Who lets whom see their activities. Each athlete says yes or no about another, on their own shard and for themself only; two
 * are friends while both say yes (contracts/README.md, "Friends").
 */
@Component
public class Friendships {

    /** In the order of the list. */
    enum Status { FRIENDS, ASKS_YOU, ASKED }

    record Friend(Athlete athlete, Status status) {
    }

    /** contracts/events/friendship.schema.json */
    record FriendshipEvent(String athleteId, String friendId, boolean accepted, long version) {
    }

    private record Answer(boolean yes, Instant at) {
    }

    private record Other(Athlete athlete, Answer answer) {
    }

    /** @param before null if nothing was said before */
    private record Said(Boolean before, long version) {
    }

    private final Shards shards;
    private final People people;
    private final Outbox outbox;
    private final String topic;

    Friendships(Shards shards, People people, Outbox outbox, ActivityProperties properties) {
        this.shards = shards;
        this.people = people;
        this.outbox = outbox;
        this.topic = properties.topics().friendships();
    }

    Friend befriend(Athlete me, String friendId) {
        if (me.athleteId().equals(friendId)) {
            throw new InvalidInput("friendId", "must be somebody else");
        }
        var friend = people.find(friendId).orElseThrow(NotFound::new);
        say(me.athleteId(), friendId, true);
        return new Friend(friend, saysYes(friendId, me.athleteId()) ? Status.FRIENDS : Status.ASKED);
    }

    void unfriend(Athlete me, String friendId) {
        people.find(friendId).orElseThrow(NotFound::new);
        say(me.athleteId(), friendId, false);
    }

    /**
     * One row, and one event if the answer is another one. Two changes of the same pair wait for each other at the row, so
     * their events are in the outbox in the order of their versions. A no that is repeated declines what was asked since.
     */
    private void say(String athleteId, String friendId, boolean yes) {
        var shard = shards.of(athleteId);
        shard.inTransaction(() -> {
            shard.db().sql("""
                    INSERT INTO friendships (athlete_id, friend_id, accepted, version, changed_at)
                    VALUES (:athlete, :friend, :yes, nextval('friendship_versions'), clock_timestamp())
                    ON CONFLICT (athlete_id, friend_id) DO UPDATE
                    SET accepted = excluded.accepted, changed_at = clock_timestamp(),
                        version = CASE WHEN friendships.accepted = excluded.accepted THEN friendships.version
                                       ELSE nextval('friendship_versions') END
                    WHERE NOT (friendships.accepted AND excluded.accepted)
                    RETURNING old.accepted AS before, new.version AS version""")
                    .param("athlete", athleteId).param("friend", friendId).param("yes", yes)
                    .query((row, n) -> new Said(row.getObject("before", Boolean.class), row.getLong("version"))).optional()
                    .filter(said -> !Objects.equals(said.before(), yes))
                    .ifPresent(said -> outbox.add(shard, topic, athleteId + "|" + friendId,
                            new FriendshipEvent(athleteId, friendId, yes, said.version())));
            return null;
        });
    }

    /** Friends first, then those who ask, then those asked; by name. */
    List<Friend> of(Athlete me) {
        var mine = shards.of(me.athleteId()).db()
                .sql("SELECT friend_id, accepted, changed_at FROM friendships WHERE athlete_id = ?").param(me.athleteId())
                .query((row, n) -> Map.entry(row.getString("friend_id"), answer(row))).list().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        var asked = shards.holding(mine.keySet().stream().filter(id -> mine.get(id).yes()).toList());
        return shards.ask(shards.all(), shard -> shard.db().sql("""
                        SELECT a.id, a.name, a.country, f.accepted, f.changed_at FROM athletes a
                        LEFT JOIN friendships f ON f.athlete_id = a.id AND f.friend_id = :me AND f.accepted
                        WHERE a.id = ANY(:asked) OR a.id IN (SELECT athlete_id FROM friendships WHERE friend_id = :me AND accepted)""")
                        .param("me", me.athleteId()).param("asked", asked.getOrDefault(shard, List.of()).toArray(String[]::new))
                        .query((row, n) -> new Other(People.map(row, n), row.getBoolean("accepted") ? answer(row) : null)).list())
                .stream().flatMap(List::stream)
                .map(other -> new Friend(other.athlete(), status(mine.get(other.athlete().athleteId()), other.answer())))
                .filter(friend -> friend.status() != null)
                .sorted(comparing(Friend::status).thenComparing(Friend::athlete, People.BY_NAME)).toList();
    }

    /** How they stand for me, or null. That they said no isn't told. */
    private static Status status(Answer mine, Answer theirYes) {
        if (mine != null && mine.yes()) {
            return theirYes != null ? Status.FRIENDS : Status.ASKED;
        }
        return theirYes != null && (mine == null || mine.at().isBefore(theirYes.at())) ? Status.ASKS_YOU : null;
    }

    /** Whom they say yes about: they are friends with those who say so too. */
    public List<String> acceptedBy(String athleteId) {
        return shards.of(athleteId).db().sql("SELECT friend_id FROM friendships WHERE athlete_id = ? AND accepted")
                .param(athleteId).query(String.class).list();
    }

    /** One's own activities, and those of friends. */
    public boolean maySee(Athlete me, String athleteId) {
        return me.athleteId().equals(athleteId)
                || saysYes(athleteId, me.athleteId()) && saysYes(me.athleteId(), athleteId);
    }

    private boolean saysYes(String athleteId, String friendId) {
        return shards.of(athleteId).db()
                .sql("SELECT EXISTS (SELECT FROM friendships WHERE athlete_id = ? AND friend_id = ? AND accepted)")
                .params(athleteId, friendId).query(Boolean.class).single();
    }

    private static Answer answer(ResultSet row) throws SQLException {
        return new Answer(row.getBoolean("accepted"), row.getTimestamp("changed_at").toInstant());
    }
}
