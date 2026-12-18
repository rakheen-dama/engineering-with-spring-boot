package com.engineeringwithspringboot.showcase.youtube.video.uploads;

import com.engineeringwithspringboot.showcase.youtube.video.clips.Status;
import com.engineeringwithspringboot.showcase.youtube.video.support.InvalidInput;
import com.engineeringwithspringboot.showcase.youtube.video.support.Refused;
import com.engineeringwithspringboot.showcase.youtube.video.support.Refused.Code;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** What uploads need of the clips' rows besides their status, which only {@code clips.Changes} changes. */
@Component
class UploadRows {

    static final int MOST_UNFINISHED = 3;
    private static final String COLUMNS = "id, title, summary, size_bytes, fingerprint, upload_id";

    /** Who was asked about longest ago, or has waited since then without being asked about, is next. */
    private static final String IN_TURN = " ORDER BY coalesce(attempted_at, changed_at), id LIMIT 100";

    /** {@code isNew}: by this request, so storage has to open it yet. */
    record Announced(UUID id, boolean isNew) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    UploadRows(JdbcClient jdbc, TransactionTemplate transaction) {
        this.jdbc = jdbc;
        this.transaction = transaction;
    }

    /**
     * A row for a new upload, unless the maker has three already; or the one that the same request, with the same key, made
     * before. The database decides which: a maker's key is unique. Their own row is locked, so two at once are counted.
     */
    Announced open(String maker, String title, String summary, long sizeBytes, String fingerprint, String key) {
        var id = UUID.randomUUID();
        return transaction.execute(tx -> {
            jdbc.sql("SELECT 1 FROM people WHERE id = ? FOR NO KEY UPDATE").param(maker).query(Integer.class).single();
            int inserted = jdbc.sql("""
                    INSERT INTO clips (id, maker, title, summary, status, size_bytes, fingerprint, request_key)
                    VALUES (:id, :maker, :title, :summary, 'opening', :size, :fingerprint, :key)
                    ON CONFLICT (maker, request_key) DO NOTHING""")
                    .param("id", id).param("maker", maker).param("title", title).param("summary", summary)
                    .param("size", sizeBytes).param("fingerprint", fingerprint).param("key", key, Types.VARCHAR).update();
            if (inserted == 0) {
                return announcedBefore(maker, title, summary, sizeBytes, fingerprint, key);
            }
            int open = jdbc.sql("SELECT count(*) FROM clips WHERE maker = ? AND status IN ('opening', 'unfinished')")
                    .param(maker).query(Integer.class).single();
            if (open > MOST_UNFINISHED) {
                throw new Refused(Code.TOO_MANY_UNFINISHED,
                        "you have " + MOST_UNFINISHED + " unfinished uploads; finish or discard one first");
            }
            return new Announced(id, true);
        });
    }

    private Announced announcedBefore(String maker, String title, String summary, long sizeBytes, String fingerprint, String key) {
        return jdbc.sql("""
                SELECT id, (title, summary, size_bytes, fingerprint) = (?, ?, ?, ?) AS same
                FROM clips WHERE maker = ? AND request_key = ?""")
                .params(title, summary, sizeBytes, fingerprint, maker, key)
                .query((row, n) -> {
                    if (!row.getBoolean("same")) {
                        throw new InvalidInput("Idempotency-Key", "was used for another announcement");
                    }
                    return new Announced(row.getObject("id", UUID.class), false);
                }).optional().orElseThrow(UploadRows::stillOpening);
    }

    /** The first of two equal requests is still at it, or has just failed. */
    static Refused stillOpening() {
        return new Refused(Code.BUSY, "the same request is still being worked on; try again in a moment");
    }

    /** Storage didn't open it, so there never was one. */
    void forget(UUID id) {
        jdbc.sql("DELETE FROM clips WHERE id = ? AND status = 'opening'").param(id).update();
    }

    /** The upload, if it is this maker's and still unfinished. It has given a sign of life, and one more request is counted. */
    Optional<Upload> touch(String maker, UUID id) {
        return jdbc.sql("UPDATE clips SET touched_at = now(), requests = requests + 1"
                        + " WHERE id = ? AND maker = ? AND status = 'unfinished' RETURNING " + COLUMNS)
                .params(id, maker).query(UploadRows::upload).optional();
    }

    Optional<Status> status(String maker, UUID id) {
        return jdbc.sql("SELECT status FROM clips WHERE id = ? AND maker = ?").params(id, maker)
                .query((row, n) -> Status.of(row.getString(1))).optional();
    }

    /**
     * Notes a part, if the upload is still unfinished, and says how many are noted now; empty if it isn't. The clip's row is
     * held meanwhile: else the parts could be cleared away before this one is there.
     */
    Optional<Integer> note(UUID id, int part, Storage.StoredPart stored) {
        return transaction.execute(tx -> {
            int noted = jdbc.sql("""
                    INSERT INTO upload_parts (clip_id, part, etag, bytes)
                    SELECT id, ?, ?, ? FROM clips WHERE id = ? AND status = 'unfinished' FOR SHARE
                    ON CONFLICT (clip_id, part) DO UPDATE SET etag = excluded.etag, bytes = excluded.bytes""")
                    .params(part, stored.etag(), stored.bytes(), id).update();
            return noted == 0 ? Optional.<Integer>empty()
                    : Optional.of(jdbc.sql("SELECT count(*) FROM upload_parts WHERE clip_id = ?").param(id)
                            .query(Integer.class).single());
        });
    }

    // ── For the sweep ──

    void attempted(UUID id) {
        jdbc.sql("UPDATE clips SET attempted_at = now() WHERE id = ?").param(id).update();
    }

    /** Finished more than 10 s ago, and storage hasn't said that it is done. */
    List<Upload> stuckInFinishing() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM clips WHERE status = 'finishing'"
                + " AND changed_at < now() - interval '10 seconds'" + IN_TURN).query(UploadRows::upload).list();
    }

    /** Still {@code finishing}, and has been for over a minute. */
    boolean finishingForLong(UUID id) {
        return jdbc.sql("SELECT count(*) FROM clips WHERE id = ? AND status = 'finishing'"
                + " AND changed_at < now() - interval '1 minute'").param(id).query(Integer.class).single() == 1;
    }

    List<UUID> silentForADay() {
        return jdbc.sql("SELECT id FROM clips WHERE status = 'unfinished' AND touched_at < now() - interval '24 hours' LIMIT 100")
                .query(UUID.class).list();
    }

    /** Discarded, and their parts are still in storage. */
    List<Upload> toClearAway() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM clips WHERE status = 'discarded' AND upload_id IS NOT NULL"
                + IN_TURN).query(UploadRows::upload).list();
    }

    void clearedAway(UUID id) {
        jdbc.sql("UPDATE clips SET upload_id = NULL WHERE id = ? AND status = 'discarded'").param(id).update();
    }

    /** Rows whose upload was never opened: the process died in between. */
    void forgetNeverOpened() {
        jdbc.sql("DELETE FROM clips WHERE status = 'opening' AND changed_at < now() - interval '1 minute'").update();
    }

    /** Nobody asks for them any more, and their parts are gone. */
    void forgetDiscarded() {
        jdbc.sql("DELETE FROM clips WHERE status = 'discarded' AND upload_id IS NULL"
                + " AND changed_at < now() - interval '30 days'").update();
    }

    private static Upload upload(ResultSet row, int number) throws SQLException {
        return new Upload(row.getObject("id", UUID.class), row.getString("title"), row.getString("summary"),
                row.getLong("size_bytes"), row.getString("fingerprint"), row.getString("upload_id"));
    }
}
