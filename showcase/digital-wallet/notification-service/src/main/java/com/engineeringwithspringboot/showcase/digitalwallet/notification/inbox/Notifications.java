package com.engineeringwithspringboot.showcase.digitalwallet.notification.inbox;

import com.engineeringwithspringboot.showcase.digitalwallet.notification.movements.Movement;
import com.engineeringwithspringboot.showcase.digitalwallet.notification.support.Fact;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What people were told. Every query names the person it is for, and a movement is told once, however often its event
 * comes.
 */
@Component
public class Notifications {

    public record Item(String movementId, String kind, String text, Instant occurredAt, Instant storedAt, boolean read,
                       List<Fact> facts) {
    }

    public record Page(List<Item> items, String nextCursor, long unread) {
    }

    private record Row(long seq, Item item) {
    }

    private final JdbcClient db;

    Notifications(JdbcClient db) {
        this.db = db;
    }

    public void store(Movement movement) {
        db.sql("""
                INSERT INTO notifications (movement_id, user_id, kind, text, occurred_at)
                VALUES (:id, :user, :kind, :text, :at) ON CONFLICT (movement_id) DO NOTHING""")
                .param("id", movement.movementId()).param("user", movement.userId())
                .param("kind", movement.kind().name()).param("text", Wording.of(movement))
                .param("at", movement.occurredAt().atOffset(ZoneOffset.UTC)).update();
    }

    Page page(String userId, int limit, Cursor after) {
        var rows = db.sql("SELECT * FROM notifications WHERE user_id = :user"
                + (after == null ? "" : " AND (occurred_at, seq) < (:at, :seq)")
                + " ORDER BY occurred_at DESC, seq DESC LIMIT :limit")
                .param("user", userId).param("limit", limit + 1)
                .param("at", after == null ? null : after.occurredAt()).param("seq", after == null ? null : after.seq())
                .query(Notifications::row).list();
        var more = rows.size() > limit;
        var shown = more ? rows.subList(0, limit) : rows;
        var unread = db.sql("SELECT count(*) FROM notifications WHERE user_id = :user AND read_at IS NULL")
                .param("user", userId).query(Long.class).single();
        var next = more ? Cursor.after(shown.getLast().item().occurredAt(), shown.getLast().seq()).text() : null;
        return new Page(shown.stream().map(Row::item).toList(), next, unread);
    }

    void markRead(String userId) {
        db.sql("UPDATE notifications SET read_at = now() WHERE user_id = :user AND read_at IS NULL")
                .param("user", userId).update();
    }

    private static Row row(ResultSet row, int number) throws SQLException {
        var occurredAt = row.getTimestamp("occurred_at").toInstant();
        var storedAt = row.getTimestamp("stored_at").toInstant();
        return new Row(row.getLong("seq"), new Item(row.getString("movement_id"), row.getString("kind"),
                row.getString("text"), occurredAt, storedAt, row.getTimestamp("read_at") != null,
                List.of(new Fact("notified", "notification stored " + Wording.took(Duration.between(occurredAt, storedAt))
                        + " after the money moved"))));
    }
}
