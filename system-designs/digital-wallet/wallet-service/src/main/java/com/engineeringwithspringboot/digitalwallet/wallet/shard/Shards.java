package com.engineeringwithspringboot.digitalwallet.wallet.shard;

import com.engineeringwithspringboot.digitalwallet.wallet.WalletProperties;
import com.engineeringwithspringboot.digitalwallet.wallet.web.ApiException;
import com.zaxxer.hikari.HikariDataSource;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;

/**
 * The ledger's databases. With one shard (episodes 1-11) that is the service's own database. With more (episode 12),
 * shard n > 0 is a database next to it named {@code <database>_shard_<n>} on the same server, with its own pool and
 * the same migrations; a user's accounts live on the shard their user id hashes to.
 */
@Component
public class Shards implements DisposableBean {

    private final List<Shard> shards = new ArrayList<>();
    private final List<HikariDataSource> extraPools = new ArrayList<>();

    Shards(DataSource primary, WalletProperties properties) {
        var base = (HikariDataSource) primary;
        var database = databaseOf(base.getJdbcUrl());
        shards.add(shard(0, database, primary));
        for (int n = 1; n < properties.shards(); n++) {
            var name = database + "_shard_" + n;
            var pool = pool(base, withDatabase(base.getJdbcUrl(), name), "wallet-shard-" + n);
            extraPools.add(pool);
            Flyway.configure().dataSource(pool).locations("classpath:db/wallet").load().migrate();
            shards.add(shard(n, name, pool));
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

    /** The shard a new account for {@code userId} goes to. */
    public Shard forUser(String userId) {
        return shards.get(Math.floorMod(userId.hashCode(), shards.size()));
    }

    /** The shard holding a user's account; 404 for an id that names no shard of this ledger. */
    public Shard ofAccount(String accountId) {
        var index = AccountIds.shardOf(accountId);
        if (index < 0 || index >= shards.size()) {
            throw ApiException.notFound("no account " + accountId);
        }
        return shards.get(index);
    }

    /** A pool like {@code base} (same user, size and session settings) on another database. */
    public static HikariDataSource pool(HikariDataSource base, String jdbcUrl, String name) {
        var pool = new HikariDataSource();
        pool.setPoolName(name);
        pool.setJdbcUrl(jdbcUrl);
        pool.setUsername(base.getUsername());
        pool.setPassword(base.getPassword());
        pool.setMaximumPoolSize(base.getMaximumPoolSize());
        pool.setConnectionTimeout(base.getConnectionTimeout());
        pool.setConnectionInitSql(base.getConnectionInitSql());
        pool.setDataSourceProperties(base.getDataSourceProperties());     // socketTimeout: no call waits forever
        return pool;
    }

    public static String databaseOf(String jdbcUrl) {
        var path = jdbcUrl.substring(jdbcUrl.indexOf('/', "jdbc:postgresql://".length()) + 1);
        var query = path.indexOf('?');
        return query < 0 ? path : path.substring(0, query);
    }

    public static String withDatabase(String jdbcUrl, String database) {
        var start = jdbcUrl.indexOf('/', "jdbc:postgresql://".length()) + 1;
        var query = jdbcUrl.indexOf('?', start);
        return jdbcUrl.substring(0, start) + database + (query < 0 ? "" : jdbcUrl.substring(query));
    }

    private static Shard shard(int index, String database, DataSource dataSource) {
        return new Shard(index, database, dataSource, JdbcClient.create(dataSource),
                new DataSourceTransactionManager(dataSource));
    }

    @Override
    public void destroy() {
        extraPools.forEach(HikariDataSource::close);
    }
}
