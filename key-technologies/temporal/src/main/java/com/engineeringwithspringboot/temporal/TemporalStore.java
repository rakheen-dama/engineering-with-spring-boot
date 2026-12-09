package com.engineeringwithspringboot.temporal;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Component;

/**
 * A read-only look at the tables the Temporal server keeps in Postgres
 * (schema: temporalio/temporal schema/postgresql/v12/temporal/schema.sql). Not a DataSource bean:
 * a second one would switch off Spring Boot's auto-configured DataSource for the app's tables.
 */
@Component
public class TemporalStore {

    private final JdbcClient jdbc;

    TemporalStore(TemporalProperties properties) {
        var store = properties.store();
        this.jdbc = JdbcClient.create(new DriverManagerDataSource(store.url(), store.username(), store.password()));
    }

    /** The history shard that owns each workflow id (one row per run in {@code executions}). */
    public List<Integer> shardsOf(String workflowIdPrefix) {
        return jdbc.sql("SELECT shard_id FROM executions WHERE workflow_id LIKE :prefix ORDER BY workflow_id")
                .param("prefix", workflowIdPrefix + "%")
                .query(Integer.class).list();
    }

    /** The shard that owns one workflow id, or -1 if Temporal has no row for it. */
    public int shardOf(String workflowId) {
        return jdbc.sql("SELECT shard_id FROM current_executions WHERE workflow_id = :id")
                .param("id", workflowId).query(Integer.class).optional().orElse(-1);
    }

    /** How many history shards the cluster was created with (fixed for its lifetime). */
    public int shardCount() {
        return jdbc.sql("SELECT count(*) FROM shards").query(Integer.class).single();
    }

    /** Rows of the workflow's event history: one per batch of events written together, not one per event. */
    public int historyNodes(String workflowId) {
        return jdbc.sql("""
                        SELECT count(*) FROM history_node h
                        JOIN executions e ON e.shard_id = h.shard_id AND e.run_id = h.tree_id
                        WHERE e.workflow_id = :id""")
                .param("id", workflowId).query(Integer.class).single();
    }

    /** User timers the workflow is waiting on right now (mutable state, one row each). */
    public int pendingTimers(String workflowId) {
        return jdbc.sql("""
                        SELECT count(*) FROM timer_info_maps t
                        JOIN current_executions c ON c.shard_id = t.shard_id AND c.namespace_id = t.namespace_id
                         AND c.workflow_id = t.workflow_id AND c.run_id = t.run_id
                        WHERE c.workflow_id = :id""")
                .param("id", workflowId).query(Integer.class).single();
    }
}
