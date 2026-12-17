package com.engineeringwithspringboot.topk.counter.store;

import com.engineeringwithspringboot.topk.counter.CounterProperties;
import com.zaxxer.hikari.HikariDataSource;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One pool per shard database, each migrated at startup (db/counter). Not DataSource beans: Boot's own DataSource and
 * Flyway auto-configuration are off for this service (counter-service.yaml), since there is no single database.
 */
@Component
public class ShardDatabases implements AutoCloseable {

    /** A shard: its JDBC client, and transactions on it. */
    public record Shard(int index, JdbcClient db, TransactionTemplate tx) {
    }

    private final List<HikariDataSource> pools = new ArrayList<>();
    private final List<Shard> shards = new ArrayList<>();

    ShardDatabases(CounterProperties properties) {
        var database = properties.database();
        for (var url : database.urls()) {
            var pool = new HikariDataSource();
            pool.setJdbcUrl(url.strip());
            pool.setUsername(database.username());
            pool.setPassword(database.password());
            pool.setMaximumPoolSize(database.poolSize());
            pool.setPoolName("shard-" + shards.size());
            pool.setConnectionTimeout(5_000);       // a shard that's down fails a flush in 5 s, not Hikari's 30
            pool.addDataSourceProperty("socketTimeout", "30");   // and a shard that stops answering, within 30 s
            pools.add(pool);
            Flyway.configure().dataSource(pool).locations("classpath:db/counter").load().migrate();
            shards.add(new Shard(shards.size(), JdbcClient.create(pool),
                    new TransactionTemplate(new DataSourceTransactionManager(pool))));
        }
    }

    public List<Shard> all() {
        return shards;
    }

    public Shard get(int index) {
        return shards.get(index);
    }

    public int count() {
        return shards.size();
    }

    @Override
    public void close() {
        pools.forEach(HikariDataSource::close);
    }
}
