package com.engineeringwithspringboot.datamodeling.db;

import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What one piece of work cost Postgres, as Postgres reports it:
 * <ul>
 *   <li>rows inserted, updated or deleted in one schema, from
 *   <a href="https://www.postgresql.org/docs/18/monitoring-stats.html#MONITORING-PG-STAT-ALL-TABLES-VIEW">
 *   {@code pg_stat_xact_user_tables}</a> (foreign-key cascades included, since they run as ordinary updates).
 *   The view also holds counts of the connection's earlier transactions until the backend flushes them (at most
 *   once a second, when idle), so the work is measured as the change from a reading taken at its start;</li>
 *   <li>bytes of write-ahead log, from the WAL insert position before and after the commit.</li>
 * </ul>
 * The WAL position belongs to the whole server, so the figure also holds whatever other sessions wrote meanwhile
 * (other requests, other databases, autovacuum). It is exact only on a quiet server: the tests run one thing at a
 * time with autovacuum off; under {@code bootRun} treat it as approximate.
 */
@Component
public class Cost {

    public record Measured<T>(T result, long rowsWritten, long walBytes) {
    }

    private record InTransaction<T>(T result, long rowsWritten) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public Cost(JdbcClient jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactions);
    }

    /** Runs {@code work} in one transaction; options' own {@code @Transactional} methods join it. */
    public <T> Measured<T> of(String schema, Supplier<T> work) {
        String before = jdbc.sql("SELECT pg_current_wal_insert_lsn()::text").query(String.class).single();
        InTransaction<T> done = tx.execute(status -> {
            long start = rowsWritten(schema);
            T result = work.get();
            return new InTransaction<>(result, rowsWritten(schema) - start);
        });
        long wal = jdbc.sql("SELECT pg_wal_lsn_diff(pg_current_wal_insert_lsn(), ?::pg_lsn)::bigint")
                .param(before).query(Long.class).single();
        return new Measured<>(done.result(), done.rowsWritten(), wal);
    }

    private long rowsWritten(String schema) {
        return jdbc.sql("""
                SELECT coalesce(sum(n_tup_ins + n_tup_upd + n_tup_del), 0)
                FROM pg_stat_xact_user_tables WHERE schemaname = ?
                """).param(schema).query(Long.class).single();
    }

    public Measured<Void> of(String schema, Runnable work) {
        return of(schema, () -> {
            work.run();
            return null;
        });
    }
}
