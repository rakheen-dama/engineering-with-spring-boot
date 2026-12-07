package com.engineeringwithspringboot.scalingwrites.sharding;

import com.engineeringwithspringboot.scalingwrites.ScalingWritesProperties;
import com.zaxxer.hikari.HikariDataSource;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Episodes 6-7: one database per shard, {@code ewsb_shard_0} to {@code ewsb_shard_<max-1>}, each
 * with its own connection pool and its own Flyway run of {@code db/shard}.
 *
 * <p>Demo shortcut: the shards are databases on the same Postgres server as everything else, so
 * routing, balance and resharding are real but the extra hardware is not. In production each
 * shard is its own server (or its own cluster).
 */
@Component
public class Shards implements AutoCloseable {

    private final List<HikariDataSource> dataSources = new ArrayList<>();
    private final List<JdbcClient> clients = new ArrayList<>();

    public Shards(DataSource main, JdbcConnectionDetails connection, ScalingWritesProperties props) {
        var admin = JdbcClient.create(main);
        for (int shard = 0; shard < props.sharding().max(); shard++) {
            String name = "ewsb_shard_" + shard;
            createDatabaseIfMissing(admin, name);
            var ds = new HikariDataSource();
            ds.setPoolName("shard-" + shard);
            ds.setJdbcUrl(connection.getJdbcUrl().replaceFirst("(jdbc:postgresql://[^/]+/)[^?]*", "$1" + name));
            ds.setUsername(connection.getUsername());
            ds.setPassword(connection.getPassword());
            ds.setMaximumPoolSize(8);
            Flyway.configure().dataSource(ds).locations("classpath:db/shard").load().migrate();
            dataSources.add(ds);
            clients.add(JdbcClient.create(ds));
        }
    }

    /** How many shard databases exist (the most the module can reshard to). */
    public int max() {
        return clients.size();
    }

    public JdbcClient jdbc(int shard) {
        return clients.get(shard);
    }

    public DataSource dataSource(int shard) {
        return dataSources.get(shard);
    }

    @Override
    public void close() {
        dataSources.forEach(HikariDataSource::close);
    }

    private static void createDatabaseIfMissing(JdbcClient admin, String name) {
        boolean exists = admin.sql("SELECT count(*) > 0 FROM pg_database WHERE datname = ?")
                .param(name).query(Boolean.class).single();
        if (exists) return;
        try {
            admin.sql("CREATE DATABASE " + name).update();   // name is ours, not user input
        } catch (DataAccessException e) {
            // Another instance created it a moment ago (duplicate_database): fine.
        }
    }
}
