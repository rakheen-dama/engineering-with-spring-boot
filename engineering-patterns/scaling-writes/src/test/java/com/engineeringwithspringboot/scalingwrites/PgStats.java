package com.engineeringwithspringboot.scalingwrites;

import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.time.Instant;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * What Postgres itself says a workload cost: WAL bytes and row writes. Contracts assert on these
 * numbers instead of on timings, so they are deterministic.
 *
 * <p>Since Postgres 15, each backend keeps its table statistics locally and publishes them only
 * after a commit when it has been idle for a while, or when it exits. So before reading, we
 * evict the pool's connections (their backends exit and publish), then wait until the numbers
 * stop moving.
 */
public final class PgStats {

    /** Totals since the server started, over every table in the database. Scans = table reads (sequential or index). */
    public record Snapshot(long walBytes, long updates, long hotUpdates, long inserts, long scans) {

        public Snapshot minus(Snapshot earlier) {
            return new Snapshot(walBytes - earlier.walBytes, updates - earlier.updates,
                    hotUpdates - earlier.hotUpdates, inserts - earlier.inserts, scans - earlier.scans);
        }

        public long rowWrites() {
            return updates + inserts;
        }

        /** Share of updates that were HOT: a new row version on the same page, and no index writes. */
        public double hotRatio() {
            return updates == 0 ? 1.0 : (double) hotUpdates / updates;
        }
    }

    public static Snapshot take(DataSource dataSource) {
        return take(dataSource, null, 0);
    }

    /** Waits until at least {@code minRowWrites} row writes since {@code since} are visible. */
    public static Snapshot take(DataSource dataSource, Snapshot since, long minRowWrites) {
        var jdbc = JdbcClient.create(dataSource);
        var deadline = Instant.now().plus(Duration.ofSeconds(20));
        evict(dataSource);
        var previous = read(jdbc);
        while (true) {
            pause();
            var current = read(jdbc);
            boolean enough = since == null || current.minus(since).rowWrites() >= minRowWrites;
            boolean settled = current.updates() == previous.updates()
                    && current.hotUpdates() == previous.hotUpdates()
                    && current.inserts() == previous.inserts()
                    && current.scans() == previous.scans();
            if ((enough && settled) || Instant.now().isAfter(deadline)) return current;
            evict(dataSource);
            previous = current;
        }
    }

    private static Snapshot read(JdbcClient jdbc) {
        return jdbc.sql("""
                        SELECT pg_wal_lsn_diff(pg_current_wal_lsn(), '0/0')::bigint,
                               coalesce(sum(n_tup_upd), 0)::bigint,
                               coalesce(sum(n_tup_hot_upd), 0)::bigint,
                               coalesce(sum(n_tup_ins), 0)::bigint,
                               coalesce(sum(seq_scan + coalesce(idx_scan, 0)), 0)::bigint
                        FROM pg_stat_user_tables
                        """)
                .query((rs, _) -> new Snapshot(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5)))
                .single();
    }

    private static void evict(DataSource dataSource) {
        if (dataSource instanceof HikariDataSource hikari && hikari.getHikariPoolMXBean() != null) {
            hikari.getHikariPoolMXBean().softEvictConnections();
        }
    }

    private static void pause() {
        try {
            Thread.sleep(300);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private PgStats() {
    }
}
