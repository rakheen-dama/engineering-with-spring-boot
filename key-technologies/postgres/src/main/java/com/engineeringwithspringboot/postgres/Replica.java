package com.engineeringwithspringboot.postgres;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Episodes 9 and 9b: the hot standby. Deliberately not a second {@code DataSource} bean: that would make
 * Spring Boot back off from configuring the primary one. The pool connects lazily, on first use.
 */
@Component
public class Replica implements AutoCloseable {

    private final HikariDataSource dataSource;
    private final JdbcClient jdbc;

    public Replica(ReplicaProperties properties) {
        dataSource = DataSourceBuilder.create().type(HikariDataSource.class)
                .url(properties.url()).username(properties.username()).password(properties.password())
                .build();
        dataSource.setMaximumPoolSize(5);
        dataSource.setPoolName("replica");
        jdbc = JdbcClient.create(dataSource);
    }

    public JdbcClient jdbc() {
        return jdbc;
    }

    @Override
    public void close() {
        dataSource.close();
    }
}
