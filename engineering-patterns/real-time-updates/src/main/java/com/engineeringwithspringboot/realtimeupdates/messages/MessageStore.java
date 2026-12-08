package com.engineeringwithspringboot.realtimeupdates.messages;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Postgres is the source of truth for every strategy. Each transport only tells a client about
 * rows that are already committed here, and a client that missed something asks again with its
 * cursor.
 */
@Repository
public class MessageStore {

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;
    private final CommitGate gate;

    public MessageStore(JdbcClient jdbc, ApplicationEventPublisher events, CommitGate gate) {
        this.jdbc = jdbc;
        this.events = events;
        this.gate = gate;
    }

    // ── Episode 1: the cursor is the global id ──────────────────────────────────────────────

    /**
     * Takes the next id from the sequence and commits. Ids are handed out when the insert runs,
     * but become visible when the transaction commits, and those two orders can differ.
     */
    @Transactional
    public Message insertWithGlobalId(long roomId, NewMessage message) {
        var saved = jdbc.sql("""
                        INSERT INTO messages (room_id, author, body) VALUES (?, ?, ?)
                        RETURNING id, room_id, id AS seq, author, body, created_at""")
                .params(roomId, message.author(), message.body())
                .query(MessageStore::map)
                .single();
        gate.beforeCommit(message);
        return saved;
    }

    /** "Everything newer than the last id I saw." Misses a row that commits after a higher id. */
    public List<Message> afterId(long roomId, long afterId) {
        return jdbc.sql("""
                        SELECT id, room_id, id AS seq, author, body, created_at FROM messages
                        WHERE room_id = ? AND seq IS NULL AND id > ? ORDER BY id""")
                .params(roomId, afterId)
                .query(MessageStore::map)
                .list();
    }

    // ── Episode 2 onwards: the cursor is the room's own sequence ─────────────────────────────

    /**
     * Bumps the room's counter and inserts the message in one transaction. The upsert locks the
     * room's row until commit, so the next writer to this room waits: within a room, seq order is
     * commit order, and a reader that has seen seq n has seen everything before it.
     *
     * <p>Cost: writes to one room are serialized. That is the lesson's "funnel related messages
     * through one partition" answer to ordering; different rooms still write in parallel.
     */
    @Transactional
    public Message append(long roomId, NewMessage message) {
        long seq = jdbc.sql("""
                        INSERT INTO rooms (id, last_seq) VALUES (?, 1)
                        ON CONFLICT (id) DO UPDATE SET last_seq = rooms.last_seq + 1
                        RETURNING last_seq""")
                .param(roomId)
                .query(Long.class)
                .single();
        var saved = jdbc.sql("""
                        INSERT INTO messages (room_id, seq, author, body) VALUES (?, ?, ?, ?)
                        RETURNING id, room_id, seq, author, body, created_at""")
                .params(roomId, seq, message.author(), message.body())
                .query(MessageStore::map)
                .single();
        gate.beforeCommit(message);
        events.publishEvent(new MessagePosted(saved)); // acted on after commit (FanoutRelay)
        return saved;
    }

    public List<Message> afterSeq(long roomId, long afterSeq) {
        return jdbc.sql("""
                        SELECT id, room_id, seq, author, body, created_at FROM messages
                        WHERE room_id = ? AND seq > ? ORDER BY seq""")
                .params(roomId, afterSeq)
                .query(MessageStore::map)
                .list();
    }

    private static Message map(ResultSet rs, int row) throws SQLException {
        return new Message(rs.getLong("id"), rs.getLong("room_id"), rs.getLong("seq"),
                rs.getString("author"), rs.getString("body"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
