package com.engineeringwithspringboot.cassandra.messages;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Episode 1 ❌: messages keyed by the millisecond they were sent. It sorts, and it looks unique, until two
 * messages reach one channel in the same millisecond. Then both have the same primary key, and an INSERT in
 * Cassandra is an upsert: the second one overwrites the first, column by column, with no error.
 */
@Component("timestamp-key")
class TimestampKey implements ChatMessages {

    private final Cql cql;
    private final InstantSource clock;
    private final PreparedStatement insert;
    private final PreparedStatement latest;

    TimestampKey(Cql cql, InstantSource clock) {
        this.cql = cql;
        this.clock = clock;
        this.insert = cql.prepare(
                "INSERT INTO chat.messages_by_time (channel_id, sent_at, author_id, content) VALUES (?, ?, ?, ?)");
        this.latest = cql.prepare(
                "SELECT channel_id, sent_at, author_id, content FROM chat.messages_by_time WHERE channel_id = ? LIMIT ?");
    }

    @Override
    public String table() {
        return "chat.messages_by_time";
    }

    @Override
    public Message post(long channelId, long authorId, String content) {
        var sentAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        cql.execute(insert.bind(channelId, sentAt, authorId, content).setConsistencyLevel(QUORUM));
        return new Message(channelId, sentAt.toString(), authorId, content, sentAt);
    }

    @Override
    public List<Message> latest(long channelId, int limit) {
        return cql.execute(latest.bind(channelId, limit).setConsistencyLevel(QUORUM)).all().stream()
                .map(row -> new Message(row.getLong("channel_id"), row.getInstant("sent_at").toString(),
                        row.getLong("author_id"), row.getString("content"), row.getInstant("sent_at")))
                .toList();
    }
}
