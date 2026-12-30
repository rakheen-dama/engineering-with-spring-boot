package com.engineeringwithspringboot.uber.location.postgres;

import com.engineeringwithspringboot.uber.location.LocationProperties;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;

/** location-service's database, opened only by the two options of episode 3 that keep positions in Postgres. */
public class PostgresDatabase implements AutoCloseable {

    private final HikariDataSource pool;
    private final JdbcClient db;

    public PostgresDatabase(LocationProperties.Database properties, String migrations) {
        var config = new HikariConfig();
        config.setJdbcUrl(properties.url());
        config.setUsername(properties.username());
        config.setPassword(properties.password());
        config.setMaximumPoolSize(8);
        config.setConnectionTimeout(5_000);
        this.pool = new HikariDataSource(config);
        Flyway.configure().dataSource(pool).locations("classpath:db/" + migrations).load().migrate();
        this.db = JdbcClient.create(pool);
    }

    JdbcClient db() {
        return db;
    }

    @Override
    public void close() {
        pool.close();
    }
}
