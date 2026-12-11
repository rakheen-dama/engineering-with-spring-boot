package com.engineeringwithspringboot.cassandra.authors;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.datastax.oss.driver.api.core.uuid.Uuids;
import com.engineeringwithspringboot.cassandra.messages.Message;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Episode 2 ❌: Cassandra refuses {@code WHERE author_id = ?} on a column that is neither key nor index, unless
 * the query says ALLOW FILTERING. With it, the query has no partition to go to: the coordinator asks for every
 * token range, and each replica reads every row of every channel to keep the few that match. It works on a
 * small table and gets slower with every message anyone posts. The rows come back in token order, so the newest
 * are found only by reading all of them.
 */
@Component("allow-filtering")
class AllowFiltering implements AuthorHistory {

    private final Cql cql;
    private final PreparedStatement insert;
    private final PreparedStatement byAuthor;

    AllowFiltering(Cql cql) {
        this.cql = cql;
        this.insert = cql.prepare(
                "INSERT INTO chat.posts_unindexed (channel_id, message_id, author_id, content) VALUES (?, ?, ?, ?)");
        this.byAuthor = cql.prepare("SELECT channel_id, message_id, author_id, content FROM chat.posts_unindexed"
                + " WHERE author_id = ? ALLOW FILTERING");
    }

    @Override
    public Message post(long channelId, long authorId, String content) {
        var id = Uuids.timeBased();
        cql.execute(insert.bind(channelId, id, authorId, content).setConsistencyLevel(QUORUM));
        return Rows.message(channelId, id, authorId, content);
    }

    @Override
    public List<Message> latest(long authorId, int limit) {
        return cql.execute(byAuthor.bind(authorId).setConsistencyLevel(QUORUM)).all().stream()
                .map(Rows::message).sorted(Rows.NEWEST_FIRST).limit(limit).toList();
    }
}
