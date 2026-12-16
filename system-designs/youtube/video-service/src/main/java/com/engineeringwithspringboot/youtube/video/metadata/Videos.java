package com.engineeringwithspringboot.youtube.video.metadata;

import com.engineeringwithspringboot.youtube.video.metadata.Video.Status;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The videos table and its upload parts. Counts its reads of a video (episode 7's contract). */
@Repository
public class Videos {

    private final JdbcClient jdbc;
    private final AtomicLong reads = new AtomicLong();

    public Videos(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(Video video) {
        jdbc.sql("""
                INSERT INTO videos (id, title, status, size_bytes, upload_mode, part_size, upload_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)""")
                .params(video.id(), video.title(), video.status().name(), video.sizeBytes(), video.uploadMode(),
                        video.partSize(), video.uploadId())
                .update();
    }

    public Optional<Video> find(UUID id) {
        reads.incrementAndGet();
        return jdbc.sql("""
                SELECT id, title, status, size_bytes, upload_mode, part_size, upload_id, media::text AS media,
                       created_at, updated_at
                FROM videos WHERE id = ?""")
                .param(id)
                .query((rs, n) -> new Video(rs.getObject("id", UUID.class), rs.getString("title"),
                        Status.valueOf(rs.getString("status")), rs.getLong("size_bytes"), rs.getString("upload_mode"),
                        rs.getObject("part_size", Long.class), rs.getString("upload_id"), rs.getString("media"),
                        rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant()))
                .optional();
    }

    /** Reads of a video from Postgres since start. */
    public long reads() {
        return reads.get();
    }

    /** Moves a video to {@code status}, unless it is already READY or ABANDONED; returns whether it moved. */
    public boolean setStatus(UUID id, Status status) {
        return jdbc.sql("""
                UPDATE videos SET status = ?, updated_at = now()
                WHERE id = ? AND status NOT IN ('READY', 'ABANDONED')""")
                .params(status.name(), id)
                .update() == 1;
    }

    /** Publishes what processing produced: the video is READY. Idempotent (a retried call writes the same). */
    public boolean publish(UUID id, String mediaJson) {
        return jdbc.sql("""
                UPDATE videos SET status = 'READY', media = ?::jsonb, updated_at = now()
                WHERE id = ? AND status <> 'ABANDONED'""")
                .params(mediaJson, id)
                .update() == 1;
    }

    /**
     * Claims an upload for completion: UPLOADING (or COMPLETING, a retried completion) becomes COMPLETING. Returns
     * whether it did; the sweep abandons only from the status it read, so exactly one of the two wins.
     */
    public boolean claimCompletion(UUID id) {
        return jdbc.sql("""
                UPDATE videos SET status = 'COMPLETING', updated_at = now()
                WHERE id = ? AND status IN ('UPLOADING', 'COMPLETING')""")
                .param(id)
                .update() == 1;
    }

    /** A completion that failed hands the upload back: COMPLETING becomes UPLOADING again. */
    public void releaseCompletion(UUID id) {
        jdbc.sql("UPDATE videos SET status = 'UPLOADING', updated_at = now() WHERE id = ? AND status = 'COMPLETING'")
                .param(id)
                .update();
    }

    /**
     * Marks an upload ABANDONED if it is still UPLOADING and untouched since the sweep read it ({@code seen}, its
     * updated_at then); returns whether it did. A completion or a part report in between wins.
     */
    public boolean abandon(UUID id, Instant seen) {
        return jdbc.sql("""
                UPDATE videos SET status = 'ABANDONED', updated_at = now()
                WHERE id = ? AND status = 'UPLOADING' AND updated_at = ?""")
                .params(id, java.sql.Timestamp.from(seen))
                .update() == 1;
    }

    /**
     * A completion claimed long ago and never finished (its process died): the upload goes back to UPLOADING, where
     * the abandon clock starts again. Only if nothing touched it since the sweep read it.
     */
    public boolean releaseStaleCompletion(UUID id, Instant seen) {
        return jdbc.sql("""
                UPDATE videos SET status = 'UPLOADING', updated_at = now()
                WHERE id = ? AND status = 'COMPLETING' AND updated_at = ?""")
                .params(id, java.sql.Timestamp.from(seen))
                .update() == 1;
    }

    /** The abandoned upload's parts are gone from storage: nothing left for the sweep to abort. */
    public void partsAborted(UUID id) {
        jdbc.sql("UPDATE videos SET upload_id = NULL WHERE id = ? AND status = 'ABANDONED'").param(id).update();
    }

    /** Records a part, and that the upload is alive (the abandoned-upload sweep goes by the last activity). */
    public void recordPart(UUID id, int partNumber, String etag, long size) {
        jdbc.sql("UPDATE videos SET updated_at = now() WHERE id = ?").param(id).update();
        jdbc.sql("""
                INSERT INTO upload_parts (video_id, part_number, etag, size_bytes) VALUES (?, ?, ?, ?)
                ON CONFLICT (video_id, part_number) DO UPDATE SET etag = excluded.etag, size_bytes = excluded.size_bytes""")
                .params(id, partNumber, etag, size)
                .update();
    }

    public record Part(int partNumber, String etag, long sizeBytes) {
    }

    public List<Part> parts(UUID id) {
        return jdbc.sql("SELECT part_number, etag, size_bytes FROM upload_parts WHERE video_id = ? ORDER BY part_number")
                .param(id)
                .query((rs, n) -> new Part(rs.getInt(1), rs.getString(2), rs.getLong(3)))
                .list();
    }

    /**
     * What the sweep looks at, oldest first: uploads unfinished and untouched (no part reported, no completion) since
     * {@code before}, and abandoned uploads whose parts weren't aborted yet (an earlier abort failed).
     */
    public List<Video> uploadingSince(Instant before) {
        return jdbc.sql("""
                SELECT id FROM videos
                WHERE (status IN ('UPLOADING', 'COMPLETING') AND updated_at < ?)
                   OR (status = 'ABANDONED' AND upload_id IS NOT NULL)
                ORDER BY updated_at LIMIT 100""")
                .param(java.sql.Timestamp.from(before))
                .query(UUID.class).list().stream()
                .map(this::find).flatMap(Optional::stream).toList();
    }
}
