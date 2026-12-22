package com.engineeringwithspringboot.showcase.strava.activity.activities;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The saved activities of one shard: plain reads and writes, no decisions. */
@Component
class ActivityTable {

    private static final TypeReference<List<StateChange>> STATES = new TypeReference<>() {
    };

    private final JsonMapper json;

    ActivityTable(JsonMapper json) {
        this.json = json;
    }

    Optional<Activity> find(JdbcClient db, String athleteId, UUID id) {
        return db.sql("SELECT * FROM activities WHERE athlete_id = ? AND id = ?").params(athleteId, id).query((row, n) ->
                new Activity(row.getString("athlete_id"), row.getObject("id", UUID.class), ActivityType.valueOf(row.getString("type")),
                        Activity.State.valueOf(row.getString("state")), json.readValue(row.getString("states"), STATES),
                        row.getTimestamp("started_at").toInstant(), row.getTimestamp("ended_at").toInstant(), figures(row),
                        row.getInt("points"), row.getString("country"), outline(row), row.getBoolean("archived"), row.getLong("version"))).optional();
    }

    static Figures figures(ResultSet row) throws SQLException {
        return new Figures(row.getLong("distance_m"), row.getInt("moving_s"), row.getInt("elapsed_s"));
    }

    Outline outline(ResultSet row) throws SQLException {
        return json.readValue(row.getString("outline"), Outline.class);
    }

    void insert(JdbcClient db, Activity a) {
        db.sql("""
                INSERT INTO activities (athlete_id, id, type, state, states, started_at, ended_at, distance_m, moving_s, elapsed_s,
                                        points, country, outline, version)
                VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)""")
                .params(a.athleteId(), a.id(), a.type().name(), a.state().name(), json.writeValueAsString(a.states()),
                        Timestamp.from(a.startedAt()), Timestamp.from(a.endedAt()), a.figures().distanceMeters(),
                        a.figures().movingSeconds(), a.figures().elapsedSeconds(), a.points(), a.country(), json.writeValueAsString(a.outline()),
                        a.version())
                .update();
    }

    /**
     * Writes what an athlete can change, and nothing of where the route is: that is the archive's, who may be at it.
     *
     * @return whether there may be a copy of the route in object storage
     */
    boolean update(JdbcClient db, Activity a) {
        return db.sql("""
                UPDATE activities SET type = ?, state = ?, outline = ?::jsonb, version = ? WHERE athlete_id = ? AND id = ?
                RETURNING copied""")
                .params(a.type().name(), a.state().name(), json.writeValueAsString(a.outline()), a.version(), a.athleteId(), a.id())
                .query(Boolean.class).single();
    }
}
