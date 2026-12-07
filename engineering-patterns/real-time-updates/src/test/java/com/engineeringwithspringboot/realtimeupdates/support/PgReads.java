package com.engineeringwithspringboot.realtimeupdates.support;

import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.time.Instant;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * How many times Postgres says the {@code messages} table was read (sequential plus index scans).
 * Contracts use it for "what does an idle client cost the database".
 *
 * <p>Since Postgres 15 a backend publishes its table statistics only now and then, or when it
 * exits. So we evict the pool's connections (their backends exit and publish), then wait until
 * the count stops moving. Same trick as scaling-writes' PgStats.
 */
public final class PgReads {

    public static long messagesTableReads(DataSource dataSource) {
        var jdbc = JdbcClient.create(dataSource);
        var deadline = Instant.now().plus(Duration.ofSeconds(5));
        evict(dataSource);
        long previous = read(jdbc);
        while (true) {
            pause();
            long current = read(jdbc);
            if (current == previous || Instant.now().isAfter(deadline)) return current;
            evict(dataSource);
            previous = current;
        }
    }

    private static long read(JdbcClient jdbc) {
        return jdbc.sql("""
                        SELECT coalesce(seq_scan, 0) + coalesce(idx_scan, 0) FROM pg_stat_user_tables
                        WHERE schemaname = 'real_time_updates' AND relname = 'messages'""")
                .query(Long.class)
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

    private PgReads() {
    }
}
