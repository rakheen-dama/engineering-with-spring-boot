package com.engineeringwithspringboot.scalingwrites.engagement;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates posts. Each post is written in both shapes, the fat {@code posts} row (episode 1)
 * and the split tables (episode 2 onwards), so every strategy can be pointed at any post.
 */
@Component
public class PostCatalog {

    private final JdbcClient jdbc;

    public PostCatalog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public long create(long userId, String content) {
        long id = jdbc.sql("SELECT nextval('post_ids')").query(Long.class).single();
        jdbc.sql("INSERT INTO posts (id, user_id, content) VALUES (?, ?, ?)")
                .params(id, userId, content).update();
        jdbc.sql("INSERT INTO post_content (post_id, user_id, content) VALUES (?, ?, ?)")
                .params(id, userId, content).update();
        jdbc.sql("INSERT INTO post_metrics (post_id) VALUES (?)").param(id).update();
        return id;
    }
}
