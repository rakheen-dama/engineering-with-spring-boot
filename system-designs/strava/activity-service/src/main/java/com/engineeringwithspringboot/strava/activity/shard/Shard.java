package com.engineeringwithspringboot.strava.activity.shard;

import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** One shard database: its JDBC client, and transactions on it. */
public record Shard(int index, JdbcClient db, TransactionTemplate tx) {

    public <T> T inTransaction(Supplier<T> work) {
        return tx.execute(status -> work.get());
    }
}
