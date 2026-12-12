package com.engineeringwithspringboot.cassandra.authors;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

import com.datastax.oss.driver.api.core.cql.BatchStatement;
import com.datastax.oss.driver.api.core.cql.DefaultBatchType;
import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.datastax.oss.driver.api.core.uuid.Uuids;
import com.engineeringwithspringboot.cassandra.messages.Message;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Episode 2: design the table for the query. {@code posts_by_author} is partitioned by author and clustered
 * newest first, so the page is one partition read from the top, on one replica set. The price is a second copy of
 * every message, written with the first in a logged batch: Cassandra's batchlog makes sure both copies land
 * eventually, even if the coordinator dies halfway (atomic, not isolated: a reader may see one before the other).
 */
@Component("by-author")
class ByAuthor implements AuthorHistory {

    private final Cql cql;
    private final PreparedStatement toChannel;
    private final PreparedStatement toAuthor;
    private final PreparedStatement byAuthor;

    ByAuthor(Cql cql) {
        this.cql = cql;
        this.toChannel = cql.prepare(
                "INSERT INTO chat.posts (channel_id, message_id, author_id, content) VALUES (?, ?, ?, ?)");
        this.toAuthor = cql.prepare(
                "INSERT INTO chat.posts_by_author (author_id, message_id, channel_id, content) VALUES (?, ?, ?, ?)");
        this.byAuthor = cql.prepare("SELECT channel_id, message_id, author_id, content FROM chat.posts_by_author"
                + " WHERE author_id = ? LIMIT ?");
    }

    @Override
    public Message post(long channelId, long authorId, String content) {
        var id = Uuids.timeBased();
        cql.execute(BatchStatement.newInstance(DefaultBatchType.LOGGED,
                        toChannel.bind(channelId, id, authorId, content),
                        toAuthor.bind(authorId, id, channelId, content))
                .setConsistencyLevel(QUORUM));
        return Rows.message(channelId, id, authorId, content);
    }

    @Override
    public List<Message> latest(long authorId, int limit) {
        return cql.execute(byAuthor.bind(authorId, limit).setConsistencyLevel(QUORUM)).all().stream()
                .map(Rows::message).toList();
    }
}
