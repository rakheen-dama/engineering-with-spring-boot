package com.engineeringwithspringboot.showcase.youtube.video.clips;

import com.engineeringwithspringboot.showcase.youtube.video.people.Bench;
import com.engineeringwithspringboot.showcase.youtube.video.support.Cursor;
import com.engineeringwithspringboot.showcase.youtube.video.support.Page;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Reads clips from Postgres. Whoever changes one is {@link Changes}. */
@Component
public class Clips {

    /** The columns {@link #clip} reads, of clips as c and benches as b. */
    static final String COLUMNS = """
            c.id, c.maker, b.id AS bench, b.name AS bench_name, c.title, c.summary, c.status, c.version, c.size_bytes, c.requests,
            c.created_at, c.uploaded_at, c.ready_at, c.length_seconds, c.published::text AS published, c.refusal_reason,
            c.refusal_text, c.processing::text AS processing""";
    private static final String SELECT = "SELECT " + COLUMNS + " FROM clips c JOIN benches b USING (maker) ";

    private static final String WAITING = "waiting";
    private static final int MOST_WAITING = 100;

    /** A bench that has something to watch, with its newest clips. */
    public record Shelved(Bench bench, Page<Clip> clips) {
    }

    /** A clip nobody seems to be working on. */
    public record Waiting(UUID clipId, Instant uploadedAt) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    Clips(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public Optional<Clip> find(UUID id) {
        return jdbc.sql(SELECT + "WHERE c.id = ?").param(id).query(this::clip).optional();
    }

    public List<Clip> find(Collection<UUID> ids) {
        return jdbc.sql(SELECT + "WHERE c.id = ANY (?)").param(new SqlArrayValue("uuid", ids.toArray())).query(this::clip).list();
    }

    /** The benches with ready clips, the one with the newest clip first, each with one page of them. */
    public List<Shelved> shelf(int limit) {
        var rows = jdbc.sql("SELECT " + COLUMNS + """

                FROM benches b CROSS JOIN LATERAL (
                    SELECT * FROM clips WHERE clips.maker = b.maker AND status = 'ready'
                    ORDER BY ready_at DESC, id DESC LIMIT ?) c
                ORDER BY c.ready_at DESC, c.id DESC""").param(limit + 1).query(this::clip).list();
        var benches = new LinkedHashMap<Bench, List<Clip>>();
        rows.forEach(clip -> benches.computeIfAbsent(clip.bench(), b -> new ArrayList<>()).add(clip));
        return benches.entrySet().stream().map(e -> new Shelved(e.getKey(), readyPage(e.getKey().id(), e.getValue(), limit)))
                .toList();
    }

    public Page<Clip> ready(Bench bench, String maker, String cursor, int limit) {
        var from = Cursor.read(readyList(bench.id()), cursor);
        var rows = jdbc.sql(SELECT + """
                WHERE c.maker = ? AND c.status = 'ready' AND (c.ready_at, c.id) < (?, ?)
                ORDER BY c.ready_at DESC, c.id DESC LIMIT ?""")
                .params(maker, Timestamp.from(from.at()), from.id(), limit + 1).query(this::clip).list();
        return readyPage(bench.id(), rows, limit);
    }

    private static Page<Clip> readyPage(String bench, List<Clip> rows, int limit) {
        return Page.of(rows, limit, last -> Cursor.of(readyList(bench), last.readyAt(), last.id()));
    }

    private static String readyList(String bench) {
        return "ready/" + bench;
    }

    /** A maker's own, whatever became of them. */
    public Page<Clip> own(String maker, String cursor, int limit) {
        var from = Cursor.read("own", cursor);
        var rows = jdbc.sql(SELECT + """
                WHERE c.maker = ? AND c.status NOT IN ('opening', 'discarded') AND (c.created_at, c.id) < (?, ?)
                ORDER BY c.created_at DESC, c.id DESC LIMIT ?""")
                .params(maker, Timestamp.from(from.at()), from.id(), limit + 1).query(this::clip).list();
        return Page.of(rows, limit, last -> Cursor.of("own", last.createdAt(), last.id()));
    }

    public List<Clip> unfinished(String maker) {
        return jdbc.sql(SELECT + "WHERE c.maker = ? AND c.status = 'unfinished' ORDER BY c.created_at DESC, c.id DESC")
                .param(maker).query(this::clip).list();
    }

    /** How many parts of these were reported; a clip without any isn't in it. */
    public Map<UUID, Integer> partsReported(Collection<UUID> ids) {
        var counts = new HashMap<UUID, Integer>();
        if (!ids.isEmpty()) {
            jdbc.sql("SELECT clip_id, count(*) FROM upload_parts WHERE clip_id = ANY (?) GROUP BY clip_id")
                    .param(new SqlArrayValue("uuid", ids.toArray()))
                    .query((row, n) -> counts.put(row.getObject(1, UUID.class), row.getInt(2))).list();
        }
        return counts;
    }

    /**
     * Uploaded or in processing, and nothing has changed for over a minute; the longest first, a page at a time. A clip that
     * changes in between leaves the list, and the others keep their places.
     */
    public Page<Waiting> waiting(String after) {
        var from = Cursor.after(WAITING, after);
        record Row(Waiting clip, Instant since) {
        }
        var rows = jdbc.sql("""
                SELECT id, uploaded_at, changed_at FROM clips
                WHERE status IN ('uploaded', 'processing') AND changed_at < now() - interval '1 minute'
                  AND (changed_at, id) > (?, ?)
                ORDER BY changed_at, id LIMIT ?""").params(Timestamp.from(from.at()), from.id(), MOST_WAITING + 1)
                .query((row, n) -> new Row(new Waiting(row.getObject("id", UUID.class), instant(row, "uploaded_at")),
                        instant(row, "changed_at"))).list();
        return Page.of(rows, MOST_WAITING, last -> Cursor.of(WAITING, last.since(), last.clip().clipId())).map(Row::clip);
    }

    /** Every clip that changed this recently. */
    List<Clip> changedWithin(Duration time) {
        return jdbc.sql(SELECT + "WHERE c.changed_at > now() - make_interval(secs => ?)").param(time.toSeconds())
                .query(this::clip).list();
    }

    Clip clip(ResultSet row, int number) throws SQLException {
        var published = row.getString("published");
        var reason = row.getString("refusal_reason");
        return new Clip(row.getObject("id", UUID.class), row.getString("maker"),
                new Bench(row.getString("bench"), row.getString("bench_name")), row.getString("title"), row.getString("summary"),
                Status.of(row.getString("status")), row.getInt("version"), row.getLong("size_bytes"), row.getInt("requests"),
                instant(row, "created_at"), instant(row, "uploaded_at"), instant(row, "ready_at"),
                row.getObject("length_seconds", Double.class),
                published == null ? null : json.readValue(published, Published.class),
                reason == null ? null : new Refusal(reason, row.getString("refusal_text")), row.getString("processing"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var at = row.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }
}
