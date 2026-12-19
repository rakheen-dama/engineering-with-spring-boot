package com.engineeringwithspringboot.strava.leaderboard.effort;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** This service's copy of the activities: what the boards are computed from. */
@Repository
public class Efforts {

    private final JdbcClient db;

    Efforts(JdbcClient db) {
        this.db = db;
    }

    public Optional<Effort> find(String athleteId, UUID activityId) {
        return db.sql("""
                SELECT activity_id, athlete_id, country, type, ended_at, metres, counts, version FROM efforts
                WHERE athlete_id = ? AND activity_id = ?""").params(athleteId, activityId)
                .query((rs, n) -> new Effort(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getTimestamp(5).toInstant(), rs.getInt(6), rs.getBoolean(7),
                        rs.getLong(8)))
                .optional();
    }

    /** Keeps the newest version: an event that comes twice, or late, changes nothing. */
    public void save(Effort e) {
        db.sql("""
                INSERT INTO efforts (activity_id, athlete_id, country, type, ended_at, day, metres, counts, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (athlete_id, activity_id) DO UPDATE SET country = excluded.country, type = excluded.type,
                    ended_at = excluded.ended_at, day = excluded.day, metres = excluded.metres,
                    counts = excluded.counts, version = excluded.version
                WHERE efforts.version < excluded.version""")
                .params(e.activityId(), e.athleteId(), e.country(), e.type(), Timestamp.from(e.endedAt()), e.day(),
                        e.metres(), e.counts(), e.version()).update();
    }

    /** An athlete's metres of a type; {@code country} and {@code day} narrow it down, null doesn't. */
    public long total(String athleteId, String type, String country, LocalDate day) {
        return db.sql("""
                SELECT coalesce(sum(metres), 0) FROM efforts
                WHERE counts AND athlete_id = :athlete AND type = :type
                  AND (:country::text IS NULL OR country = :country) AND (:day::date IS NULL OR day = :day)""")
                .param("athlete", athleteId).param("type", type).param("country", country).param("day", day)
                .query(Long.class).single();
    }
}
