package com.engineeringwithspringboot.scalingwrites.batch;

import com.engineeringwithspringboot.scalingwrites.batch.CounterDeltas.SlotKey;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Applies a batch of deltas: one statement per row that changed, sent in one round trip each.
 * Deltas for posts that do not exist go to {@code unknown_post_events} rather than vanishing.
 */
@Component
public class CounterWriter {

    private final JdbcTemplate jdbc;
    private final JdbcClient client;

    public CounterWriter(JdbcTemplate jdbc, JdbcClient client) {
        this.jdbc = jdbc;
        this.client = client;
    }

    /** Call inside the caller's transaction. */
    public void apply(CounterDeltas deltas) {
        var known = existing(Stream.concat(
                deltas.likes().keySet().stream().map(SlotKey::postId), deltas.views().keySet().stream()).toList());

        var postRows = deltas.likes().entrySet().stream()
                .filter(e -> known.contains(e.getKey().postId()) && e.getKey().slot() == SlotKey.NO_SLOT)
                .map(e -> new Object[] {e.getValue(), e.getKey().postId()})
                .toList();
        var slotRows = deltas.likes().entrySet().stream()
                .filter(e -> known.contains(e.getKey().postId()) && e.getKey().slot() != SlotKey.NO_SLOT)
                .map(e -> new Object[] {e.getKey().postId(), e.getKey().slot(), e.getValue()})
                .toList();
        var viewRows = deltas.views().entrySet().stream()
                .filter(e -> known.contains(e.getKey()))
                .map(e -> new Object[] {e.getKey(), e.getValue()})
                .toList();
        var unknownRows = Stream.concat(
                deltas.likes().entrySet().stream().filter(e -> !known.contains(e.getKey().postId()))
                        .map(e -> new Object[] {e.getKey().postId(), "like", e.getValue()}),
                deltas.views().entrySet().stream().filter(e -> !known.contains(e.getKey()))
                        .map(e -> new Object[] {e.getKey(), "view", e.getValue()}))
                .toList();

        batch("UPDATE post_metrics SET like_count = like_count + ? WHERE post_id = ?", postRows);
        batch("""
                INSERT INTO post_like_slots (post_id, slot, like_count) VALUES (?, ?, ?)
                ON CONFLICT (post_id, slot)
                DO UPDATE SET like_count = post_like_slots.like_count + excluded.like_count
                """, slotRows);
        // Views stay one row per event (it is an event log), but one statement per post.
        batch("INSERT INTO post_view_events (post_id) SELECT ? FROM generate_series(1, ?)", viewRows);
        batch("INSERT INTO unknown_post_events (post_id, kind, events) VALUES (?, ?, ?)", unknownRows);
    }

    private Set<Long> existing(List<Long> postIds) {
        if (postIds.isEmpty()) return Set.of();
        return new HashSet<>(client.sql("SELECT post_id FROM post_metrics WHERE post_id = ANY(?)")
                .param(postIds.stream().distinct().toArray(Long[]::new))
                .query(Long.class).list());
    }

    private void batch(String sql, List<Object[]> rows) {
        if (!rows.isEmpty()) jdbc.batchUpdate(sql, rows);
    }
}
