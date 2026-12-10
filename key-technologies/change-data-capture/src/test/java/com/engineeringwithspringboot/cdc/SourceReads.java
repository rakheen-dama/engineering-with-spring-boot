package com.engineeringwithspringboot.cdc;

import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * How many rows Postgres says have been read from a table (sequential plus index fetches), from
 * {@code pg_stat_user_tables}. Since Postgres 15 a backend publishes its counters only now and then, or when it
 * exits; so we evict the pool's connections (their backends exit and publish) and read until the number settles.
 */
public final class SourceReads {

    private SourceReads() {
    }

    public static long of(DataSource dataSource, String table) throws InterruptedException {
        var jdbc = JdbcClient.create(dataSource);
        long previous = -1;
        for (int i = 0; i < 40; i++) {
            if (dataSource instanceof HikariDataSource hikari && hikari.getHikariPoolMXBean() != null) {
                hikari.getHikariPoolMXBean().softEvictConnections();
            }
            Thread.sleep(250);
            long current = jdbc.sql("""
                            SELECT coalesce(seq_tup_read, 0) + coalesce(idx_tup_fetch, 0)
                            FROM pg_stat_user_tables WHERE relname = :table
                            """)
                    .param("table", table).query(Long.class).single();
            if (current == previous) return current;
            previous = current;
        }
        return previous;
    }
}
