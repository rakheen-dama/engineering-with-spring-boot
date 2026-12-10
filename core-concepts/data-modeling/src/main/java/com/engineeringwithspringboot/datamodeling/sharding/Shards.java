package com.engineeringwithspringboot.datamodeling.sharding;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLongArray;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Episode 6: four shard databases, {@code data_modeling_shard_0} to {@code _3}, each with its own pool and its own
 * Flyway run of {@code db/shard}.
 *
 * <p>Reads go through {@link #reader(int)}, which counts them per shard, so a test can see which shards a request
 * actually asked rather than trusting the option's own account.
 *
 * <p>Demo shortcut: the shards are databases on the same Postgres server, so where rows land and how many shards
 * a query asks are real, but the separate machines are not.
 */
@Component
public class Shards implements AutoCloseable {

    public static final int COUNT = 4;

    private final List<HikariDataSource> dataSources = new ArrayList<>();
    private final List<JdbcTemplate> templates = new ArrayList<>();
    private final AtomicLongArray reads = new AtomicLongArray(COUNT);

    public Shards(DataSource main, JdbcConnectionDetails connection) {
        var admin = new JdbcTemplate(main);
        for (int shard = 0; shard < COUNT; shard++) {
            String name = "data_modeling_shard_" + shard;
            createDatabaseIfMissing(admin, name);
            var ds = new HikariDataSource();
            ds.setPoolName("shard-" + shard);
            ds.setJdbcUrl(connection.getJdbcUrl().replaceFirst("(jdbc:postgresql://[^/]+/)[^?]*", "$1" + name));
            ds.setUsername(connection.getUsername());
            ds.setPassword(connection.getPassword());
            ds.setMaximumPoolSize(4);
            Flyway.configure().dataSource(ds).locations("classpath:db/shard").load().migrate();
            dataSources.add(ds);
            templates.add(new JdbcTemplate(ds));
        }
    }

    /** For writes and housekeeping. */
    public JdbcTemplate jdbc(int shard) {
        return templates.get(shard);
    }

    /** For a read a request makes: counted. */
    public JdbcTemplate reader(int shard) {
        reads.incrementAndGet(shard);
        return templates.get(shard);
    }

    /** Reads made so far, per shard. */
    public long[] readsSoFar() {
        var copy = new long[COUNT];
        for (int shard = 0; shard < COUNT; shard++) copy[shard] = reads.get(shard);
        return copy;
    }

    @Override
    public void close() {
        dataSources.forEach(HikariDataSource::close);
    }

    private static void createDatabaseIfMissing(JdbcTemplate admin, String name) {
        Boolean exists = admin.queryForObject("SELECT count(*) > 0 FROM pg_database WHERE datname = ?", Boolean.class, name);
        if (Boolean.TRUE.equals(exists)) return;
        try {
            admin.execute("CREATE DATABASE " + name);   // name is ours, not user input
        } catch (DataAccessException e) {
            // Another instance created it a moment ago (duplicate_database): fine. Anything else is a real failure.
            boolean duplicate = e.getMostSpecificCause() instanceof SQLException sql && "42P04".equals(sql.getSQLState());
            if (!duplicate) throw e;
        }
    }
}
