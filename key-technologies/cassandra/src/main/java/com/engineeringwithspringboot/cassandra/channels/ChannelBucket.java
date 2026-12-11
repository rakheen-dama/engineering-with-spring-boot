package com.engineeringwithspringboot.cassandra.channels;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Episode 9: Discord's fix. The partition key is (channel, 10-day bucket), so a partition holds at most ten days
 * of one channel, however busy, and an old channel's history is spread over many partitions (and nodes). The
 * latest page is still one partition read most of the time; a page that crosses a bucket boundary reads the next
 * bucket back, and stops at the channel's own creation bucket (its id is a Snowflake). A channel silent for months
 * makes the reader step through empty buckets: Discord accepted that, as quiet channels are rarely read.
 */
@Component("channel-bucket")
class ChannelBucket implements ChannelHistory {

    private final Cql cql;
    private final InstantSource clock;
    private final PreparedStatement insert;
    private final PreparedStatement latest;
    private final PreparedStatement before;

    ChannelBucket(Cql cql, InstantSource clock) {
        this.cql = cql;
        this.clock = clock;
        this.insert = cql.prepare("INSERT INTO chat.channel_messages_by_bucket"
                + " (channel_id, bucket, message_id, author_id, content) VALUES (?, ?, ?, ?, ?)");
        this.latest = cql.prepare("SELECT channel_id, message_id, author_id, content FROM chat.channel_messages_by_bucket"
                + " WHERE channel_id = ? AND bucket = ? LIMIT ?");
        this.before = cql.prepare("SELECT channel_id, message_id, author_id, content FROM chat.channel_messages_by_bucket"
                + " WHERE channel_id = ? AND bucket = ? AND message_id < ? LIMIT ?");
    }

    @Override
    public String table() {
        return "channel_messages_by_bucket";
    }

    @Override
    public void store(List<ChannelMessage> messages) {
        cql.executeAll(messages.stream().map(m -> insert.bind(m.channelId(), Snowflake.bucket(m.messageId()),
                m.messageId(), m.authorId(), m.content()).setConsistencyLevel(QUORUM)).toList());
    }

    @Override
    public List<ChannelMessage> page(long channelId, Long before, int limit) {
        var page = new ArrayList<ChannelMessage>();
        int first = Snowflake.bucket(channelId);
        for (int bucket = before == null ? Snowflake.bucket(clock.instant()) : Snowflake.bucket(before);
             bucket >= first && page.size() < limit; bucket--) {
            int wanted = limit - page.size();
            var statement = before == null ? latest.bind(channelId, bucket, wanted)
                    : this.before.bind(channelId, bucket, before, wanted);
            cql.execute(statement.setConsistencyLevel(QUORUM)).forEach(r -> page.add(new ChannelMessage(
                    r.getLong("channel_id"), r.getLong("message_id"), r.getLong("author_id"), r.getString("content"))));
        }
        return page;
    }
}
