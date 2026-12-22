package com.engineeringwithspringboot.showcase.strava.activity.shards;

import com.engineeringwithspringboot.showcase.strava.activity.ActivityProperties;
import com.engineeringwithspringboot.showcase.strava.activity.support.Deadline;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.stereotype.Component;

/**
 * The shard databases, and who is on which: an athlete with everything of theirs (contracts/README.md, "Shards"). A pool for
 * each; every one is brought up to date at the start, so without Postgres the service doesn't start.
 */
@Component
public class Shards implements AutoCloseable {

    private final List<HikariDataSource> pools = new ArrayList<>();
    private final List<Shard> shards = new ArrayList<>();
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    Shards(ActivityProperties properties, MeterRegistry meters) {
        var database = properties.database();
        for (var url : database.urls()) {
            Flyway.configure().dataSource(forMigrating(url, database)).locations("classpath:db/activity")
                    .load().migrate();
            pools.add(new HikariDataSource(config(url, database, meters)));
            shards.add(new Shard(shards.size(), database.urls().size(), new ShardConnections(pools.getLast())));
        }
    }

    /** A connection of its own, since the pool's give up after 3 s; but a Postgres that stands still ends the start, too. */
    private static DataSource forMigrating(String url, ActivityProperties.Database database) {
        var source = new PGSimpleDataSource();
        source.setURL(url);
        source.setUser(database.username());
        source.setPassword(database.password());
        source.setConnectTimeout(3);                                // s
        source.setLoginTimeout(5);                                  // s
        source.setSocketTimeout(60);                                // s: how long a step of a migration may take
        return source;
    }

    private HikariConfig config(String url, ActivityProperties.Database database, MeterRegistry meters) {
        var config = new HikariConfig();
        config.setPoolName("shard-" + (pools.size() + 1));
        config.setMetricRegistry(meters);
        config.setJdbcUrl(url);
        config.setUsername(database.username());
        config.setPassword(database.password());
        config.setMaximumPoolSize(database.poolSize());
        config.setConnectionTimeout(ShardConnections.WAIT);         // ms; then the request is answered 503
        config.setValidationTimeout(ShardConnections.WAIT);
        config.setConnectionInitSql("SET statement_timeout = '3s'; SET lock_timeout = '3s'");
        config.addDataSourceProperty("connectTimeout", 3);          // s
        config.addDataSourceProperty("loginTimeout", 5);            // s; else the pool would allow a new connection 1 s in all
        config.addDataSourceProperty("socketTimeout", 30);          // s; a request's is shorter (ShardConnections)
        config.addDataSourceProperty("logServerErrorDetail", false);     // it quotes the row
        return config;
    }

    public List<Shard> all() {
        return shards;
    }

    public Shard of(String athleteId) {
        try {
            var digest = MessageDigest.getInstance("MD5").digest(athleteId.getBytes(StandardCharsets.UTF_8));
            return shards.get((int) Long.remainderUnsigned(ByteBuffer.wrap(digest).getLong(), shards.size()));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The shards these athletes are on, each with its own of them. */
    public Map<Shard, List<String>> holding(Collection<String> athleteIds) {
        var holding = new LinkedHashMap<Shard, List<String>>();
        athleteIds.forEach(id -> holding.computeIfAbsent(of(id), shard -> new ArrayList<>()).add(id));
        return holding;
    }

    /** Asks them all at the same time, so that four that are slow take no longer than one. If one fails, the whole does. */
    public <T> List<T> ask(Collection<Shard> some, Function<Shard, T> question) {
        if (some.size() == 1) {
            return List.of(question.apply(some.iterator().next()));
        }
        var deadline = Deadline.current();
        var answers = some.stream().map(shard -> CompletableFuture.supplyAsync(
                () -> Deadline.within(deadline, () -> question.apply(shard)), threads)).toList();
        try {
            return answers.stream().map(CompletableFuture::join).toList();
        } catch (CompletionException e) {
            throw e.getCause() instanceof RuntimeException cause ? cause : e;
        }
    }

    @Override
    public void close() {
        threads.shutdown();
        pools.forEach(HikariDataSource::close);
    }
}
