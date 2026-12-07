package com.engineeringwithspringboot.scalingwrites.engagement;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Reads counts from the split tables (episode 2 onwards). */
@Component
public class MetricsReader {

    private final JdbcClient jdbc;

    public MetricsReader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The post's own counter plus every slot row it may have (episode 8). Readers always add up
     * the slots, so writers can start splitting a hot post without telling anyone.
     */
    public long likes(long postId) {
        return jdbc.sql("""
                        SELECT m.like_count
                               + coalesce((SELECT sum(s.like_count) FROM post_like_slots s
                                           WHERE s.post_id = m.post_id), 0)
                        FROM post_metrics m
                        WHERE m.post_id = ?
                        """)
                .param(postId).query(Long.class).optional()
                .orElseThrow(() -> new PostNotFoundException(postId));
    }

    /** A full count over the event log. Fine for a demo; production reads a periodic rollup. */
    public long views(long postId) {
        return jdbc.sql("SELECT count(*) FROM post_view_events WHERE post_id = ?")
                .param(postId).query(Long.class).single();
    }
}
