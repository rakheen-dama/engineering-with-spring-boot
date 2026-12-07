package com.engineeringwithspringboot.scalingwrites.split;

import com.engineeringwithspringboot.scalingwrites.engagement.EngagementStrategy;
import com.engineeringwithspringboot.scalingwrites.engagement.MetricsReader;
import com.engineeringwithspringboot.scalingwrites.engagement.PostNotFoundException;
import com.engineeringwithspringboot.scalingwrites.engagement.WriteResult;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Episode 2: the same writes against tables shaped for them (vertical partitioning).
 *
 * <ul>
 *   <li>A like updates a narrow {@code post_metrics} row whose counter is not indexed, on a page
 *       with free space: a HOT update. No index is touched and the WAL record is tiny.</li>
 *   <li>A view is appended to {@code post_view_events}: no row is rewritten at all.</li>
 * </ul>
 *
 * <p>Cost: "trending" can no longer use an index on the counter; it becomes a periodic job.
 * And it is still one commit per event, which episode 3 runs into.
 */
@Component("split")
public class SplitEngagementStrategy implements EngagementStrategy {

    private final JdbcClient jdbc;
    private final MetricsReader reader;

    public SplitEngagementStrategy(JdbcClient jdbc, MetricsReader reader) {
        this.jdbc = jdbc;
        this.reader = reader;
    }

    @Override
    public WriteResult like(long postId) {
        int rows = jdbc.sql("UPDATE post_metrics SET like_count = like_count + 1 WHERE post_id = ?")
                .param(postId).update();
        if (rows == 0) throw new PostNotFoundException(postId);
        return WriteResult.STORED;
    }

    @Override
    public WriteResult view(long postId) {
        jdbc.sql("INSERT INTO post_view_events (post_id) VALUES (?)").param(postId).update();
        return WriteResult.STORED;
    }

    @Override
    public long likes(long postId) {
        return reader.likes(postId);
    }

    @Override
    public long views(long postId) {
        return reader.views(postId);
    }
}
