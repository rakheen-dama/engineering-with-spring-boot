package com.engineeringwithspringboot.scalingwrites.naive;

import com.engineeringwithspringboot.scalingwrites.engagement.EngagementStrategy;
import com.engineeringwithspringboot.scalingwrites.engagement.PostNotFoundException;
import com.engineeringwithspringboot.scalingwrites.engagement.WriteResult;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Episode 1: one atomic UPDATE per event on the fat {@code posts} row.
 *
 * <p>It is correct (no lost updates: the increment happens in the database). It is also
 * expensive: {@code like_count} and {@code view_count} are indexed, so Postgres cannot do a
 * HOT update. Every like writes a whole new copy of the row, content included, plus a new
 * entry in all four indexes, and one commit (one WAL flush) per event.
 */
@Component("naive")
public class NaiveEngagementStrategy implements EngagementStrategy {

    private final JdbcClient jdbc;

    public NaiveEngagementStrategy(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public WriteResult like(long postId) {
        increment("UPDATE posts SET like_count = like_count + 1 WHERE id = ?", postId);
        return WriteResult.STORED;
    }

    @Override
    public WriteResult view(long postId) {
        increment("UPDATE posts SET view_count = view_count + 1 WHERE id = ?", postId);
        return WriteResult.STORED;
    }

    @Override
    public long likes(long postId) {
        return count("SELECT like_count FROM posts WHERE id = ?", postId);
    }

    @Override
    public long views(long postId) {
        return count("SELECT view_count FROM posts WHERE id = ?", postId);
    }

    private void increment(String sql, long postId) {
        if (jdbc.sql(sql).param(postId).update() == 0) throw new PostNotFoundException(postId);
    }

    private long count(String sql, long postId) {
        return jdbc.sql(sql).param(postId).query(Long.class).optional()
                .orElseThrow(() -> new PostNotFoundException(postId));
    }
}
