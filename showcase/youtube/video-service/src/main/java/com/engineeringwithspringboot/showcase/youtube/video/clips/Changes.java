package com.engineeringwithspringboot.showcase.youtube.video.clips;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every change of a clip's status (contracts/README.md, "A clip's status"), each in <b>one statement that asks for the
 * status it may come from</b>. So of two that happen at once, one finds that there is nothing left to change, and gets
 * nothing back. What changed goes to Redis at once, with its new version.
 */
@Component
public class Changes {

    /** Parts are of use while a clip is uploaded, no longer. */
    private static final String CHANGE = """
            WITH changed AS (
                UPDATE clips SET %s WHERE id = ? AND %s RETURNING *
            ), parts_gone AS (
                DELETE FROM upload_parts USING changed
                WHERE clip_id = changed.id AND changed.status IN ('ready', 'refused', 'discarded')
            )
            SELECT %s, cardinality(c.runs) AS run_count FROM changed c JOIN benches b USING (maker)""";

    /** {@code runs}: how many have been told to start, this one included. */
    public record Started(Clip clip, int runs) {
    }

    private final JdbcClient jdbc;
    private final Clips clips;
    private final ClipCache cache;
    private final JsonMapper json;

    Changes(JdbcClient jdbc, Clips clips, ClipCache cache, JsonMapper json) {
        this.jdbc = jdbc;
        this.clips = clips;
        this.cache = cache;
        this.json = json;
    }

    /** Storage's upload is there: the clip's version 1. */
    public Optional<Clip> opened(UUID id, String uploadId) {
        return change(id, "status = 'unfinished', upload_id = ?", "status = 'opening'", List.of(uploadId));
    }

    /** "That was all of it." From here on only storage decides what becomes of it. */
    public Optional<Clip> finishing(UUID id) {
        return change(id, "status = 'finishing'", "status = 'unfinished'", List.of());
    }

    /** Storage has put the file together. */
    public Optional<Clip> uploaded(UUID id) {
        return change(id, "status = 'uploaded', uploaded_at = now()", "status = 'finishing'", List.of());
    }

    public Optional<Clip> discard(UUID id) {
        return change(id, "status = 'discarded'", "status = 'unfinished'", List.of());
    }

    /** Nothing was heard of the upload for a day. */
    public Optional<Clip> abandon(UUID id) {
        return change(id, "status = 'discarded'",
                "status = 'unfinished' AND touched_at < now() - interval '24 hours'", List.of());
    }

    /** It was finished, and storage has neither the file nor its parts. */
    public Optional<Clip> lost(UUID id) {
        return change(id, "status = 'discarded'", "status = 'finishing'", List.of());
    }

    /**
     * This run may start. An event proves that the file is there, so this ends {@code finishing} too. From
     * {@code processing} nothing changes but that a new run is noted: one more, however often it asks.
     */
    public Optional<Started> start(UUID id, String run) {
        var started = jdbc.sql(CHANGE.formatted("""
                        version = version + CASE status WHEN 'processing' THEN 0 ELSE 1 END,
                        changed_at = CASE status WHEN 'processing' THEN changed_at ELSE now() END,
                        status = 'processing', uploaded_at = coalesce(uploaded_at, now()),
                        runs = CASE WHEN ? = ANY (runs) THEN runs ELSE array_append(runs, ?) END""",
                        "status IN ('finishing', 'uploaded', 'processing')", Clips.COLUMNS))
                .params(run, run, id).query((row, n) -> new Started(clips.clip(row, n), row.getInt("run_count"))).optional();
        started.ifPresent(yes -> cache.put(yes.clip()));
        return started;
    }

    public Optional<Clip> publish(UUID id, Published published, double lengthSeconds, Processing processing) {
        return change(id, "status = 'ready', ready_at = now(), published = ?::jsonb, length_seconds = ?, processing = ?::jsonb",
                "status = 'processing'",
                List.of(json.writeValueAsString(published), lengthSeconds, json.writeValueAsString(processing)));
    }

    public Optional<Clip> refuse(UUID id, Refusal refusal, Processing processing) {
        return change(id, "status = 'refused', refusal_reason = ?, refusal_text = ?, processing = ?::jsonb",
                "status = 'processing'", List.of(refusal.reason(), refusal.text(), json.writeValueAsString(processing)));
    }

    /**
     * The clip as it is, for a request that found nothing left to change. The process that changed it may have died before it
     * told Redis, so Redis is told now.
     */
    public Optional<Clip> unchanged(UUID id) {
        var clip = clips.find(id);
        clip.ifPresent(cache::put);
        return clip;
    }

    private Optional<Clip> change(UUID id, String to, String from, List<Object> values) {
        var changed = jdbc.sql(CHANGE.formatted("version = version + 1, changed_at = now(), " + to, from, Clips.COLUMNS))
                .params(Stream.concat(values.stream(), Stream.of(id)).toList()).query(clips::clip).optional();
        changed.ifPresent(cache::put);
        return changed;
    }
}
