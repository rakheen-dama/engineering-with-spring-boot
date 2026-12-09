package com.engineeringwithspringboot.timescaledb.db;

import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Runs a {@link Query}, or runs it under {@code EXPLAIN ANALYZE} and returns the {@link Plan}. */
@Component
public class Explain {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcClient jdbc;

    public Explain(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    /** Executes the query for real (ANALYZE), so the plan carries actual rows and buffers. */
    public Plan plan(Query query) {
        var json = jdbc.sql("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + query.sql())
                .params(query.params())
                .query(String.class)
                .single();
        return Plan.from(JSON.readTree(json));
    }

    public JdbcClient.StatementSpec statement(Query query) {
        return jdbc.sql(query.sql()).params(query.params());
    }
}
