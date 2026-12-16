package com.engineeringwithspringboot.digitalwallet.wallet.shard;

import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.TransactionTemplate;

/** One wallet database: shard 0 is the service's own ({@code wallet}), shards 1-3 are {@code wallet_shard_<n>}. */
public record Shard(int index, String database, DataSource dataSource, JdbcClient db, PlatformTransactionManager transactions) {

    /** Runs {@code work} in one local transaction on this shard, at {@code isolation}. */
    public <T> T inTransaction(Isolation isolation, Supplier<T> work) {
        var template = new TransactionTemplate(transactions);
        template.setIsolationLevel(isolation.value());
        return template.execute(status -> work.get());
    }

    /** The server's current WAL position: a write committed before this call is at or before it (episode 11). */
    public String walPosition() {
        return db.sql("SELECT pg_current_wal_lsn()::text").query(String.class).single();
    }
}
