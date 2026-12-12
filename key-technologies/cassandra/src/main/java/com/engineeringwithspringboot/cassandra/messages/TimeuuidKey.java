package com.engineeringwithspringboot.cassandra.messages;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.datastax.oss.driver.api.core.uuid.Uuids;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Episode 1: messages keyed by a {@code timeuuid}, a version-1 UUID that carries its time. It sorts by time like
 * the timestamp did, but it never repeats: within one millisecond it counts up in 100 ns ticks, and its node and
 * clock-sequence bits differ from other clients' ({@link TimeUuids}). Discord used Snowflake ids for the same reason
 * (episode 9).
 */
@Component("timeuuid-key")
class TimeuuidKey implements ChatMessages {

    private final Cql cql;
    private final TimeUuids ids;
    private final PreparedStatement insert;
    private final PreparedStatement latest;

    TimeuuidKey(Cql cql, InstantSource clock) {
        this.cql = cql;
        this.ids = new TimeUuids(clock);
        this.insert = cql.prepare(
                "INSERT INTO chat.messages (channel_id, message_id, author_id, content) VALUES (?, ?, ?, ?)");
        this.latest = cql.prepare(
                "SELECT channel_id, message_id, author_id, content FROM chat.messages WHERE channel_id = ? LIMIT ?");
    }

    @Override
    public String table() {
        return "chat.messages";
    }

    @Override
    public Message post(long channelId, long authorId, String content) {
        var messageId = ids.next();
        cql.execute(insert.bind(channelId, messageId, authorId, content).setConsistencyLevel(QUORUM));
        return new Message(channelId, messageId.toString(), authorId, content,
                Instant.ofEpochMilli(Uuids.unixTimestamp(messageId)));
    }

    @Override
    public List<Message> latest(long channelId, int limit) {
        return cql.execute(latest.bind(channelId, limit).setConsistencyLevel(QUORUM)).all().stream()
                .map(row -> {
                    var id = row.getUuid("message_id");
                    return new Message(row.getLong("channel_id"), id.toString(), row.getLong("author_id"),
                            row.getString("content"), Instant.ofEpochMilli(Uuids.unixTimestamp(id)));
                })
                .toList();
    }
}
