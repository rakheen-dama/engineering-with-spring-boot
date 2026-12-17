package com.engineeringwithspringboot.topk.counter.store;

import com.engineeringwithspringboot.topk.counter.window.Ranked;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/** One SQL read, kept as text and parameters so it can be run, or run under EXPLAIN ANALYZE (episodes 8 and 9). */
public record Query(String sql, List<Object> params) {

    public static Query of(String sql, Object... params) {
        return new Query(sql, List.of(params));
    }

    /** Runs a query whose rows are (video_id, views). */
    public List<Ranked> ranked(JdbcClient db) {
        return db.sql(sql).params(params).query((rs, i) -> new Ranked(rs.getString(1), rs.getLong(2))).list();
    }
}
