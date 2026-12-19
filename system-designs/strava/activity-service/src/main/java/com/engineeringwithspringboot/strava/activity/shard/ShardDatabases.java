package com.engineeringwithspringboot.strava.activity.shard;

import com.engineeringwithspringboot.strava.activity.ActivityProperties;
import com.zaxxer.hikari.HikariDataSource;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One pool per shard database, each migrated at startup (db/activity). Not DataSource beans: Boot's own DataSource
 * and Flyway auto-configuration are off for this service (activity-service.yaml), since there is no single database.
 */
@Component
public class ShardDatabases implements AutoCloseable {

    private final List<HikariDataSource> pools = new ArrayList<>();
    private final List<Shard> shards = new ArrayList<>();

    ShardDatabases(ActivityProperties properties) {
        var database = properties.database();
        for (var url : database.urls()) {
            var pool = new HikariDataSource();
            pool.setJdbcUrl(url.strip());
            pool.setUsername(database.username());
            pool.setPassword(database.password());
            pool.setMaximumPoolSize(database.poolSize());
            pool.setPoolName("shard-" + shards.size());
            pool.setConnectionTimeout(4_000);       // under the gateway's 5 s read timeout
            pool.setConnectionInitSql("SET lock_timeout = '3s'");    // and so is every wait for a lock
            pool.addDataSourceProperty("socketTimeout", "30");
            pools.add(pool);
            Flyway.configure().dataSource(pool).locations("classpath:db/activity").load().migrate();
            shards.add(new Shard(shards.size(), JdbcClient.create(pool),
                    new TransactionTemplate(new JdbcTransactionManager(pool))));
        }
    }

    public List<Shard> all() {
        return shards;
    }

    @Override
    public void close() {
        pools.forEach(HikariDataSource::close);
    }
}
