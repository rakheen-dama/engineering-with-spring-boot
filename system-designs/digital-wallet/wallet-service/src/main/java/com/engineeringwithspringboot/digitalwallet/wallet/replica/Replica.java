package com.engineeringwithspringboot.digitalwallet.wallet.replica;

import com.engineeringwithspringboot.digitalwallet.wallet.WalletProperties;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shard;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shards;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.sql.DataSource;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Episode 11: the streaming replica, one pool per shard's database there, opened on first use. Not a DataSource bean:
 * a second one would turn Boot's own DataSource auto-configuration off.
 */
@Component
public class Replica implements DisposableBean {

    private final WalletProperties properties;
    private final HikariDataSource primary;
    private final Map<Integer, HikariDataSource> pools = new ConcurrentHashMap<>();

    Replica(WalletProperties properties, DataSource primary) {
        this.properties = properties;
        this.primary = (HikariDataSource) primary;
    }

    public JdbcClient db(Shard shard) {
        return JdbcClient.create(pools.computeIfAbsent(shard.index(), n -> Shards.pool(primary,
                Shards.withDatabase(properties.replica().url(), shard.database()), "wallet-replica-" + n)));
    }

    /** Whether the replica has replayed the WAL up to {@code lsn}, waiting up to {@code wait} for it. */
    public boolean caughtUp(Shard shard, String lsn, Duration wait) {
        var deadline = Instant.now().plus(wait);
        while (true) {
            Boolean replayed = db(shard).sql("SELECT pg_last_wal_replay_lsn() >= CAST(:lsn AS pg_lsn)")
                    .param("lsn", lsn).query(Boolean.class).single();
            if (Boolean.TRUE.equals(replayed)) {
                return true;
            }
            if (Instant.now().isAfter(deadline)) {
                return false;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    @Override
    public void destroy() {
        pools.values().forEach(HikariDataSource::close);
    }
}
