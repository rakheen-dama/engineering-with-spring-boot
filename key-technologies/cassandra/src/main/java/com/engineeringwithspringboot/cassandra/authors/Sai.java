package com.engineeringwithspringboot.cassandra.authors;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.datastax.oss.driver.api.core.uuid.Uuids;
import com.engineeringwithspringboot.cassandra.messages.Message;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Episode 2: a Storage-Attached Index on {@code author_id}. Each node indexes the rows it holds, so a replica
 * reads only the author's rows instead of every row. But the index is local to each node: the query still names
 * no partition, so the coordinator still asks every token range, which is every node. Good for a question asked
 * now and then; the one the app asks on every page view gets its own table ({@code by-author}).
 */
@Component("sai")
class Sai implements AuthorHistory {

    private final Cql cql;
    private final PreparedStatement insert;
    private final PreparedStatement byAuthor;

    Sai(Cql cql) {
        this.cql = cql;
        this.insert = cql.prepare(
                "INSERT INTO chat.posts_indexed (channel_id, message_id, author_id, content) VALUES (?, ?, ?, ?)");
        this.byAuthor = cql.prepare(
                "SELECT channel_id, message_id, author_id, content FROM chat.posts_indexed WHERE author_id = ?");
    }

    @Override
    public Message post(long channelId, long authorId, String content) {
        var id = Uuids.timeBased();
        cql.execute(insert.bind(channelId, id, authorId, content).setConsistencyLevel(QUORUM));
        return Rows.message(channelId, id, authorId, content);
    }

    @Override
    public List<Message> latest(long authorId, int limit) {
        // The index finds the author's rows, in token order: newest first is still sorted here.
        return cql.execute(byAuthor.bind(authorId).setConsistencyLevel(QUORUM)).all().stream()
                .map(Rows::message).sorted(Rows.NEWEST_FIRST).limit(limit).toList();
    }
}
