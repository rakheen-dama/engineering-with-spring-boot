package com.engineeringwithspringboot.showcase.strava.leaderboard.efforts;

import com.engineeringwithspringboot.showcase.strava.leaderboard.boards.Board;
import com.engineeringwithspringboot.showcase.strava.leaderboard.boards.Score;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** This service's copy of the activities: what the boards are computed from. */
@Repository
public class Efforts {

    private static final int AT_ONCE = 500;

    private final JdbcClient db;

    Efforts(JdbcClient db) {
        this.db = db;
    }

    Optional<Effort> find(String athleteId, UUID activityId) {
        return db.sql("""
                SELECT athlete_id, activity_id, country, type, ended_at, metres, counts, version FROM efforts
                WHERE athlete_id = ? AND activity_id = ?""").params(athleteId, activityId)
                .query((rs, _) -> new Effort(rs.getString(1), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                        rs.getTimestamp(5).toInstant(), rs.getLong(6), rs.getBoolean(7), rs.getLong(8)))
                .optional();
    }

    /** Keeps the newest version: an event that comes twice, or late, changes nothing. */
    void save(Effort e) {
        db.sql("""
                INSERT INTO efforts (athlete_id, activity_id, country, type, ended_at, day, metres, counts, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (athlete_id, activity_id) DO UPDATE SET country = excluded.country, type = excluded.type,
                    ended_at = excluded.ended_at, day = excluded.day, metres = excluded.metres,
                    counts = excluded.counts, version = excluded.version
                WHERE efforts.version < excluded.version""")
                .params(e.athleteId(), e.activityId(), e.country(), e.type(), Timestamp.from(e.endedAt()), e.day(),
                        e.metres(), e.counts(), e.version()).update();
    }

    /** An athlete's metres on a board. */
    Score score(Board board, String athleteId) {
        long metres = db.sql("""
                SELECT coalesce(sum(metres), 0) FROM efforts
                WHERE counts AND athlete_id = :athlete AND type = :type
                  AND (:region = 'world' OR country = :region) AND (:day::date IS NULL OR day = :day)""")
                .param("athlete", athleteId).param("type", board.type()).param("region", board.region())
                .param("day", board.day()).query(Long.class).single();
        return new Score(board, athleteId, metres);
    }

    /** Every place on the all-time boards, handed on in parts. Ends early, with -1, if one isn't taken. */
    public long totals(Predicate<List<Score>> taken) {
        return handOn(db.sql("""
                SELECT type, coalesce(country, 'world') AS region, NULL::date AS day, athlete_id, sum(metres) AS metres
                FROM efforts WHERE counts
                GROUP BY GROUPING SETS ((type, country, athlete_id), (type, athlete_id))"""), taken);
    }

    /** The same for the boards of every day after {@code day}. */
    public long days(LocalDate day, Predicate<List<Score>> taken) {
        return handOn(db.sql("""
                SELECT type, coalesce(country, 'world') AS region, day, athlete_id, sum(metres) AS metres
                FROM efforts WHERE counts AND day > ?
                GROUP BY GROUPING SETS ((type, country, day, athlete_id), (type, day, athlete_id))""").param(day), taken);
    }

    private static long handOn(JdbcClient.StatementSpec query, Predicate<List<Score>> taken) {
        long places = 0;
        var some = new ArrayList<Score>();
        try (var scores = query.withFetchSize(AT_ONCE).query((rs, _) -> new Score(new Board(rs.getString("type"),
                rs.getString("region"), rs.getObject("day", LocalDate.class)), rs.getString("athlete_id"), rs.getLong("metres")))
                .stream()) {
            for (var score : (Iterable<Score>) scores::iterator) {
                some.add(score);
                places++;
                if (some.size() == AT_ONCE) {
                    if (!taken.test(some)) {
                        return -1;
                    }
                    some.clear();
                }
            }
        }
        return some.isEmpty() || taken.test(some) ? places : -1;
    }
}
