package com.engineeringwithspringboot.strava.activity.domain;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The activities table of one shard: plain reads and writes, no decisions. */
@Component
class ActivityTable {

    private static final TypeReference<List<StateChange>> STATES = new TypeReference<>() {
    };
    private static final String SELECT = """
            SELECT id, athlete_id, type, state, states, started_at, ended_at, distance_m, moving_s, elapsed_s, points,
                   archived, version
            FROM activities WHERE athlete_id = ? AND id = ?""";

    private final JsonMapper json;

    ActivityTable(JsonMapper json) {
        this.json = json;
    }

    /** A new activity, unless the id is already there. */
    void insertIfAbsent(JdbcClient db, String athleteId, UUID id, ActivityType type, StateChange started, Instant now) {
        db.sql("""
                INSERT INTO activities (id, athlete_id, type, state, states, started_at, received_at)
                VALUES (?, ?, ?, 'RECORDING', ?::jsonb, ?, ?) ON CONFLICT DO NOTHING""")
                .params(id, athleteId, type.name(), json.writeValueAsString(List.of(started)),
                        Timestamp.from(started.at()), Timestamp.from(now)).update();
    }

    Optional<Activity> find(JdbcClient db, String athleteId, UUID id) {
        return db.sql(SELECT).params(athleteId, id).query(this::map).optional();
    }

    /**
     * Whether points may still be added: the activity isn't there yet, or it isn't complete. One request per
     * activity at a time gets past the lock (held to the end of the transaction), so points can't slip in behind a
     * save. An advisory lock: until it is completed, an activity may have no row to lock.
     */
    boolean takesPoints(JdbcClient db, String athleteId, UUID id) {
        lockId(db, athleteId, id);
        return db.sql("SELECT state = 'RECORDING' FROM activities WHERE athlete_id = ? AND id = ?")
                .params(athleteId, id).query(Boolean.class).optional().orElse(true);
    }

    void lockId(JdbcClient db, String athleteId, UUID id) {
        db.sql("SELECT pg_advisory_xact_lock(hashtext(?))").param(athleteId + "|" + id).query((rs, n) -> 0).single();
    }

    Activity lock(JdbcClient db, String athleteId, UUID id) {
        return db.sql(SELECT + " FOR UPDATE").params(athleteId, id).query(this::map).optional()
                .orElseThrow(() -> new NotFoundException("no activity " + id));
    }

    /** Writes everything that can change, and moves the version on. */
    void update(JdbcClient db, Activity a) {
        db.sql("""
                UPDATE activities SET type = ?, state = ?, states = ?::jsonb, started_at = ?, ended_at = ?,
                       distance_m = ?, moving_s = ?, elapsed_s = ?, points = ?, version = ?
                WHERE athlete_id = ? AND id = ?""")
                .params(a.type().name(), a.state().name(), json.writeValueAsString(a.states()),
                        Timestamp.from(a.startedAt()), a.endedAt() == null ? null : Timestamp.from(a.endedAt()),
                        a.distanceMeters(), a.movingSeconds(), a.elapsedSeconds(), a.points(), a.version(),
                        a.athleteId(), a.id())
                .update();
    }

    boolean copied(JdbcClient db, String athleteId, UUID id) {
        return db.sql("SELECT copied FROM activities WHERE athlete_id = ? AND id = ?").params(athleteId, id)
                .query(Boolean.class).single();
    }

    private Activity map(ResultSet rs, int row) throws SQLException {
        var ended = rs.getTimestamp("ended_at");
        return new Activity(rs.getObject("id", UUID.class), rs.getString("athlete_id"),
                ActivityType.valueOf(rs.getString("type")), Activity.State.valueOf(rs.getString("state")),
                json.readValue(rs.getString("states"), STATES), rs.getTimestamp("started_at").toInstant(),
                ended == null ? null : ended.toInstant(), rs.getInt("distance_m"), rs.getInt("moving_s"),
                rs.getInt("elapsed_s"), rs.getInt("points"), rs.getBoolean("archived"), rs.getLong("version"));
    }
}
