package com.engineeringwithspringboot.showcase.strava.activity.shards;

import com.engineeringwithspringboot.showcase.strava.activity.support.Deadline;
import com.engineeringwithspringboot.showcase.strava.activity.support.Fact;
import com.engineeringwithspringboot.showcase.strava.activity.support.OutageLog;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** One of the databases: everything of the athletes that {@link Shards} puts here. */
public final class Shard {

    private static final long LOCK_TIMEOUT = 3_000;

    private final int index;
    private final int of;
    private final ShardConnections connections;
    private final JdbcClient db;
    private final TransactionTemplate transaction;
    private final OutageLog log;

    Shard(int index, int of, ShardConnections connections) {
        this.index = index;
        this.of = of;
        this.connections = connections;
        this.db = JdbcClient.create(connections);
        this.transaction = new TransactionTemplate(new JdbcTransactionManager(connections));
        this.log = new OutageLog(LoggerFactory.getLogger(Shard.class), "database of " + this);
    }

    public JdbcClient db() {
        return db;
    }

    /** What the job that always asks this database sees of an outage. */
    public OutageLog log() {
        return log;
    }

    boolean crowded() {
        return connections.crowded();
    }

    /** All or nothing; the whole of it, waiting for locks included, takes no longer than the request has left. */
    public <T> T inTransaction(Supplier<T> work) {
        return transaction.execute(status -> {
            long left = Deadline.millisLeft();
            db.sql("""
                    SELECT set_config('lock_timeout', :lock, true), set_config('statement_timeout', :left, true),
                           set_config('transaction_timeout', :left, true)""")
                    .param("lock", String.valueOf(Math.min(LOCK_TIMEOUT, left))).param("left", String.valueOf(left))
                    .query((row, n) -> 0).single();
            return work.get();
        });
    }

    /** Until the end of the transaction, nobody else gets past here with the same name. */
    public void lock(String name) {
        db.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))").param(name).query((row, n) -> 0).single();
    }

    /**
     * Runs a job unless another instance is at it. The lock belongs to a connection of its own, so it is gone with this
     * process, and the job may use as many transactions as it likes.
     */
    public void alone(String job, Runnable work) {
        var connection = DataSourceUtils.getConnection(connections);
        try {
            var own = JdbcClient.create(new SingleConnectionDataSource(connection, true));
            if (own.sql("SELECT pg_try_advisory_lock(hashtextextended(?, 0))").param(job).query(Boolean.class).single()) {
                try {
                    work.run();
                } finally {
                    own.sql("SELECT pg_advisory_unlock(hashtextextended(?, 0))").param(job).query(Boolean.class).single();
                }
            }
        } finally {
            DataSourceUtils.releaseConnection(connection, connections);
        }
    }

    public Fact fact() {
        return new Fact("shard", toString());
    }

    /** Counted from 1, as people do. */
    @Override
    public String toString() {
        return "shard " + (index + 1) + " of " + of;
    }
}
