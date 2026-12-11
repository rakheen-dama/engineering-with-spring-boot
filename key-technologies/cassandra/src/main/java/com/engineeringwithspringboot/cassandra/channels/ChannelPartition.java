package com.engineeringwithspringboot.cassandra.channels;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Episode 9 ❌: one partition per channel. Every page is one partition read, newest first, which is why Discord
 * started here. But a partition never stops growing: a busy channel's partition grows with every message for as
 * long as the channel lives, and big partitions are slow to compact, repair and read, all on the same three
 * replicas. Discord saw exactly that.
 */
@Component("channel-partition")
class ChannelPartition implements ChannelHistory {

    private final Cql cql;
    private final PreparedStatement insert;
    private final PreparedStatement latest;
    private final PreparedStatement before;

    ChannelPartition(Cql cql) {
        this.cql = cql;
        this.insert = cql.prepare("INSERT INTO chat.channel_messages (channel_id, message_id, author_id, content)"
                + " VALUES (?, ?, ?, ?)");
        this.latest = cql.prepare("SELECT channel_id, message_id, author_id, content FROM chat.channel_messages"
                + " WHERE channel_id = ? LIMIT ?");
        this.before = cql.prepare("SELECT channel_id, message_id, author_id, content FROM chat.channel_messages"
                + " WHERE channel_id = ? AND message_id < ? LIMIT ?");
    }

    @Override
    public String table() {
        return "channel_messages";
    }

    @Override
    public void store(List<ChannelMessage> messages) {
        cql.executeAll(messages.stream().map(m -> insert.bind(m.channelId(), m.messageId(), m.authorId(), m.content())
                .setConsistencyLevel(QUORUM)).toList());
    }

    @Override
    public List<ChannelMessage> page(long channelId, Long before, int limit) {
        var statement = before == null ? latest.bind(channelId, limit) : this.before.bind(channelId, before, limit);
        return cql.execute(statement.setConsistencyLevel(QUORUM)).all().stream()
                .map(r -> new ChannelMessage(r.getLong("channel_id"), r.getLong("message_id"), r.getLong("author_id"),
                        r.getString("content")))
                .toList();
    }
}
