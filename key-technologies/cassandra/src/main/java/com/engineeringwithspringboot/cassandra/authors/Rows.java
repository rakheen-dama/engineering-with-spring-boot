package com.engineeringwithspringboot.cassandra.authors;

import com.datastax.oss.driver.api.core.cql.Row;
import com.datastax.oss.driver.api.core.uuid.Uuids;
import com.engineeringwithspringboot.cassandra.messages.Message;
import java.time.Instant;
import java.util.Comparator;

final class Rows {

    /** By the timeuuid's own timestamp (100 ns ticks), which is the order Cassandra clusters them in. */
    static final Comparator<Message> NEWEST_FIRST =
            Comparator.comparingLong((Message m) -> java.util.UUID.fromString(m.messageId()).timestamp()).reversed();

    static Message message(Row row) {
        var id = row.getUuid("message_id");
        return new Message(row.getLong("channel_id"), id.toString(), row.getLong("author_id"),
                row.getString("content"), Instant.ofEpochMilli(Uuids.unixTimestamp(id)));
    }

    static Message message(long channelId, java.util.UUID id, long authorId, String content) {
        return new Message(channelId, id.toString(), authorId, content, Instant.ofEpochMilli(Uuids.unixTimestamp(id)));
    }

    private Rows() {
    }
}
