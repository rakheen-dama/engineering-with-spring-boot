package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Additions.Sum;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Sql;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Reads one shard for a publication. Everything in one {@link Shard#write}: nobody counts meanwhile, so the marks are true for the
 * counts beside them.
 */
@Component
class ShardReader {

    private final NetworkTime time;
    private final int keep;

    ShardReader(NetworkTime time, CounterProperties properties) {
        this.time = time;
        this.keep = properties.keep();
    }

    /** What a shard has for one window: all its loans, and its own first titles. */
    record Part(long loans, List<Title> titles) {
    }

    record Boards(Progress progress, Map<Window, Part> windows, Map<SheetSpan, Sum> sheets, Tally tally,
                  Notes<CountingFigures.SetAside> setAside, Notes<CountingFigures.Gap> gaps) {
    }

    record SheetParts(Progress progress, Map<SheetSpan, Sum> sums, Map<SheetSpan, List<Title>> titles) {
    }

    /**
     * Moves the last 60 minutes to this moment's, and reads the boards and every sheet's totals.
     *
     * @return empty if the window is further on already
     */
    Optional<Boards> boards(Shard shard, Instant now, List<SheetSpan> sheets) {
        return shard.write(minute -> {
            var db = shard.db();
            if (!LastHourMove.to(db, minute, time.start(Kind.MINUTE, now))) {
                return Optional.empty();
            }
            var windows = new EnumMap<Window, Part>(Window.class);
            for (var window : Window.values()) {
                windows.put(window, new Part(loans(db, window, now), titles(db, window, now)));
            }
            return Optional.of(new Boards(Progress.of(shard), windows, sums(db, sheets), tally(db), setAside(db), gaps(db)));
        });
    }

    /** These sheets whole, with marks of their own: a flush may have come since the boards were read. */
    SheetParts sheets(Shard shard, Collection<SheetSpan> sheets) {
        return shard.write(minute -> {
            var titles = new HashMap<SheetSpan, List<Title>>();
            sheets.forEach(sheet -> titles.put(sheet, titles(shard.db(), sheet.kind(), sheet.start())));
            return new SheetParts(Progress.of(shard), sums(shard.db(), sheets), titles);
        });
    }

    private long loans(JdbcClient db, Window window, Instant now) {
        var kind = window.kind();
        var start = window == Window.EVER ? NetworkTime.EVER : window.start(time, now);
        var end = window == Window.EVER ? NetworkTime.EVER.plusMillis(1) : window.end(time, now);
        return db.sql("SELECT coalesce(sum(loans), 0) FROM window_totals WHERE kind = ? AND start >= ? AND start < ?")
                .params(kind.text(), Sql.at(start), Sql.at(end)).query(Long.class).single();
    }

    private List<Title> titles(JdbcClient db, Window window, Instant now) {
        return switch (window) {
            case LAST_60_MINUTES -> titles(db, "loans_last_hour");
            case EVER -> titles(db, Kind.EVER.table());
            case TODAY, THIS_MONTH -> titles(db, window.kind(), window.start(time, now));
        };
    }

    private List<Title> titles(JdbcClient db, String table) {
        return db.sql("SELECT title_id, loans FROM " + table + " ORDER BY loans DESC, title_id LIMIT ?").param(keep)
                .query((row, n) -> new Title(row.getString(1), row.getLong(2))).list();
    }

    private List<Title> titles(JdbcClient db, Kind kind, Instant start) {
        return db.sql(top(kind)).params(Sql.at(start), keep).query((row, n) -> new Title(row.getString(1), row.getLong(2))).list();
    }

    /** The first titles of one hour, day or month, in the order of the index they are read from. */
    static String top(Kind kind) {
        return "SELECT title_id, loans FROM " + kind.table() + " WHERE " + kind.text() + " = ? ORDER BY loans DESC, title_id LIMIT ?";
    }

    private static Map<SheetSpan, Sum> sums(JdbcClient db, Collection<SheetSpan> sheets) {
        var sums = new HashMap<SheetSpan, Sum>();
        var spans = List.copyOf(sheets);
        spans.forEach(sheet -> sums.put(sheet, new Sum(0, 0)));
        db.sql("""
                SELECT place, loans, came_in_later FROM unnest(?::text[], ?::timestamptz[]) WITH ORDINALITY AS sheet (kind, start, place)
                JOIN window_totals USING (kind, start)""")
                .params(spans.stream().map(sheet -> sheet.kind().text()).toArray(String[]::new),
                        spans.stream().map(sheet -> sheet.start().toString()).toArray(String[]::new))
                .query(row -> {
                    sums.put(spans.get(row.getInt("place") - 1), new Sum(row.getLong("loans"), row.getLong("came_in_later")));
                });
        return sums;
    }

    private static Tally tally(JdbcClient db) {
        return db.sql("SELECT loans, repeats, row_updates FROM tallies").query(Tally.class).single();
    }

    private static Notes<CountingFigures.SetAside> setAside(JdbcClient db) {
        return new Notes<>(db.sql("SELECT count(*) FROM set_aside").query(Long.class).single(), db.sql("""
                SELECT partition, first_offset, last_offset, request_key, loans, reason, set_aside_at FROM set_aside
                ORDER BY set_aside_at DESC, id DESC LIMIT ?""").param(Notes.LATEST)
                .query((row, n) -> new CountingFigures.SetAside(row.getInt("partition"), row.getLong("first_offset"), row.getLong("last_offset"),
                        deskId(row.getString("request_key")), row.getLong("loans"), row.getString("reason"), Sql.instant(row, "set_aside_at")))
                .list());
    }

    /** {@code <deskId>:<Idempotency-Key>:<fingerprint>}. Null if there is no key, or none of that form. */
    private static String deskId(String requestKey) {
        int colon = requestKey == null ? -1 : requestKey.indexOf(':');
        return colon < 0 ? null : requestKey.substring(0, colon);
    }

    private static Notes<CountingFigures.Gap> gaps(JdbcClient db) {
        return new Notes<>(db.sql("SELECT count(*) FROM gaps").query(Long.class).single(), db.sql("""
                SELECT partition, reason, from_offset, to_offset, loaned_from, loaned_to, noticed_at FROM gaps
                ORDER BY noticed_at DESC, id DESC LIMIT ?""").param(Notes.LATEST)
                .query((row, n) -> new CountingFigures.Gap(row.getInt("partition"), row.getString("reason"), row.getLong("from_offset"),
                        row.getObject("to_offset", Long.class), Sql.instant(row, "loaned_from"), Sql.instant(row, "loaned_to"),
                        Sql.instant(row, "noticed_at")))
                .list());
    }
}
