package com.engineeringwithspringboot.vectordatabases.db;

import java.util.List;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs a {@link Query} inside its own transaction (so its {@code SET LOCAL}s apply to it alone), or runs it under
 * {@code EXPLAIN (ANALYZE, BUFFERS)} and returns the {@link Plan}.
 */
@Component
public class Explain {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public Explain(JdbcClient jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    public <T> List<T> list(Query query, RowMapper<T> rows) {
        return tx.execute(status -> {
            apply(query);
            return jdbc.sql(query.sql()).params(query.params()).query(rows).list();
        });
    }

    public List<Long> ids(Query query) {
        return list(query, (rs, n) -> rs.getLong("id"));
    }

    /** Executes the query for real (ANALYZE), so the plan carries actual rows and buffers. */
    public Plan plan(Query query) {
        return tx.execute(status -> {
            apply(query);
            var json = jdbc.sql("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + query.sql())
                    .params(query.params()).query(String.class).single();
            return Plan.from(JSON.readTree(json));
        });
    }

    private void apply(Query query) {
        // set_config(..., true) is SET LOCAL: it ends with this transaction.
        query.settings().forEach((name, value) ->
                jdbc.sql("SELECT set_config(?, ?, true)").params(name, value).query(String.class).single());
    }
}
