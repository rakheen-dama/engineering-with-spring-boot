package com.engineeringwithspringboot.strava.activity.domain;

import com.engineeringwithspringboot.strava.activity.route.RouteCodec;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The points received for an activity that isn't complete yet: one row per request. */
final class UploadChunks {

    private record Chunk(int first, byte[] data) {
    }

    private UploadChunks() {
    }

    /** At a position given by the phone. Sending it again changes nothing. */
    static void put(JdbcClient db, String athleteId, UUID activityId, int first, List<GpsPoint> points,
                    Instant now) {
        db.sql("""
                INSERT INTO upload_chunks (athlete_id, activity_id, first, points, data, received_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING""")
                .params(athleteId, activityId, first, points.size(), RouteCodec.encode(points),
                        Timestamp.from(now)).update();
    }

    /** After whatever is there. Sending it again adds it again. */
    static void append(JdbcClient db, String athleteId, UUID activityId, List<GpsPoint> points, Instant now) {
        int first = db.sql("""
                SELECT coalesce(max(first + points), 0) FROM upload_chunks WHERE athlete_id = ? AND activity_id = ?""")
                .params(athleteId, activityId).query(Integer.class).single();
        put(db, athleteId, activityId, first, points, now);
    }

    /** The points from position 0 up to the first gap. Chunks may overlap: a position is taken once. */
    static List<GpsPoint> assemble(JdbcClient db, String athleteId, UUID activityId) {
        var chunks = db.sql("""
                SELECT first, data FROM upload_chunks WHERE athlete_id = ? AND activity_id = ? ORDER BY first""")
                .params(athleteId, activityId).query((rs, n) -> new Chunk(rs.getInt(1), rs.getBytes(2))).list();
        var points = new ArrayList<GpsPoint>();
        for (var chunk : chunks) {
            if (chunk.first > points.size()) {
                break;
            }
            var decoded = RouteCodec.decode(chunk.data);
            int known = points.size() - chunk.first;
            if (known < decoded.size()) {
                points.addAll(decoded.subList(known, decoded.size()));
            }
        }
        return points;
    }

    static void delete(JdbcClient db, String athleteId, UUID activityId) {
        db.sql("DELETE FROM upload_chunks WHERE athlete_id = ? AND activity_id = ?")
                .params(athleteId, activityId).update();
    }
}
