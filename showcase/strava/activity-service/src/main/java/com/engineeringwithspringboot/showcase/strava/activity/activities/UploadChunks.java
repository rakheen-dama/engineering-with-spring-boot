package com.engineeringwithspringboot.showcase.strava.activity.activities;

import com.engineeringwithspringboot.showcase.strava.activity.routes.Points;
import com.engineeringwithspringboot.showcase.strava.activity.routes.RouteCodec;
import com.engineeringwithspringboot.showcase.strava.activity.support.Refused;
import com.engineeringwithspringboot.showcase.strava.activity.support.Refused.Code;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The points received of an activity that isn't complete yet: a row per request, at the position of its first point. */
final class UploadChunks {

    private record Piece(int first, int points) {
    }

    private UploadChunks() {
    }

    /** Sent again it changes nothing, except that somebody is still at it. */
    static void put(JdbcClient db, String athleteId, UUID id, int first, int points, byte[] data, Instant now) {
        db.sql("""
                INSERT INTO upload_chunks (athlete_id, activity_id, first, points, data, received_at) VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (athlete_id, activity_id, first) DO UPDATE SET received_at = excluded.received_at""")
                .params(athleteId, id, first, points, data, Timestamp.from(now)).update();
    }

    /**
     * The first {@code count} points. Chunks may overlap: a position is taken once, from the chunk that begins lower.
     *
     * @throws Refused with the first position that isn't there; no points were read for that
     */
    static Points assemble(JdbcClient db, String athleteId, UUID id, int count) {
        var needed = new ArrayList<Integer>();
        int end = 0;
        for (var piece : db.sql("SELECT first, points FROM upload_chunks WHERE athlete_id = ? AND activity_id = ? ORDER BY first")
                .params(athleteId, id).query(Piece.class).list()) {
            if (piece.first() > end || end >= count) {
                break;
            }
            if (piece.first() + piece.points() > end) {
                needed.add(piece.first());
                end = piece.first() + piece.points();
            }
        }
        if (end < count) {
            throw new Refused(Code.POINTS_MISSING).with("missingFrom", end);
        }
        var route = new Points(new double[count], new double[count], new long[count]);
        var filled = new int[1];
        db.sql("""
                SELECT first, data FROM upload_chunks
                WHERE athlete_id = ? AND activity_id = ? AND first = ANY(?::int[]) ORDER BY first""")
                .withFetchSize(10)                        // so the driver doesn't hold them all at once
                .params(athleteId, id, needed.toArray(Integer[]::new)).query((RowCallbackHandler) row -> {
                    var chunk = RouteCodec.decode(row.getBytes("data"));
                    int known = filled[0] - row.getInt("first");
                    int more = Math.min(chunk.size() - known, count - filled[0]);
                    System.arraycopy(chunk.lat(), known, route.lat(), filled[0], more);
                    System.arraycopy(chunk.lon(), known, route.lon(), filled[0], more);
                    System.arraycopy(chunk.at(), known, route.at(), filled[0], more);
                    filled[0] += more;
                });
        return route;
    }

    static void delete(JdbcClient db, String athleteId, UUID id) {
        db.sql("DELETE FROM upload_chunks WHERE athlete_id = ? AND activity_id = ?").params(athleteId, id).update();
    }
}
