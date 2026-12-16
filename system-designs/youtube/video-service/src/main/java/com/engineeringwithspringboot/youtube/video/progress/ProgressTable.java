package com.engineeringwithspringboot.youtube.video.progress;

import com.engineeringwithspringboot.youtube.video.VideoProperties;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The watch_progress table. Counts the rows it writes (episode 9's contract). */
@Repository
public class ProgressTable {

    /** Last arrival: every upsert writes. */
    private static final String UPSERT = """
            INSERT INTO watch_progress (viewer_id, video_id, session, seq, position_seconds)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (viewer_id, video_id) DO UPDATE
               SET session = excluded.session, seq = excluded.seq,
                   position_seconds = excluded.position_seconds, updated_at = now()""";

    /** Session and sequence: an upsert writes only if it comes after what the row holds (a row comparison). */
    private static final String UPSERT_IF_AFTER = UPSERT + """

             WHERE (excluded.session, excluded.seq) > (watch_progress.session, watch_progress.seq)""";

    private final JdbcClient jdbc;
    private final boolean ordered;
    private final AtomicLong writes = new AtomicLong();

    ProgressTable(JdbcClient jdbc, VideoProperties properties) {
        this.jdbc = jdbc;
        this.ordered = properties.progress().ordered();
    }

    /** Writes a position; returns whether a row was written. */
    public boolean write(String viewer, UUID video, Position position) {
        int rows = jdbc.sql(ordered ? UPSERT_IF_AFTER : UPSERT)
                .params(viewer, video, position.session(), position.seq(), position.positionSeconds())
                .update();
        writes.addAndGet(rows);
        return rows == 1;
    }

    public Optional<Position> read(String viewer, UUID video) {
        return jdbc.sql("SELECT session, seq, position_seconds FROM watch_progress WHERE viewer_id = ? AND video_id = ?")
                .params(viewer, video)
                .query((rs, n) -> new Position(rs.getLong(1), rs.getLong(2), rs.getDouble(3)))
                .optional();
    }

    /** A new viewing's session number. */
    public long nextSession() {
        return jdbc.sql("SELECT nextval('progress_sessions')").query(Long.class).single();
    }

    /** Rows written since start. */
    public long writes() {
        return writes.get();
    }
}
