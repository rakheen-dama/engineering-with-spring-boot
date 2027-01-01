package com.engineeringwithspringboot.showcase.topk.loancounter.shards;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.SQLException;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.postgresql.ds.PGSimpleDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * The shard databases. Partition p of {@code loans} is counted on shard p modulo their number (contracts/counting.md).
 * <p>
 * Each is brought up to date at the start: migrations, {@link Identity}, every {@link ShardPreparation}. One that can't be
 * reached is tried again every second, and nobody gets it before it is ready.
 */
@Component
public class Shards implements SmartLifecycle, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(Shards.class);

    private final CounterProperties.Database database;
    private final int partitions;
    private final Identity identity;
    private final List<ShardPreparation> preparations;
    private final List<Entry> entries = new ArrayList<>();
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final CountDownLatch stopped = new CountDownLatch(1);
    private volatile boolean running;
    private volatile String refusal;

    /** A shard, and whether it is ready. */
    private static final class Entry {
        final Shard shard;
        final HikariDataSource pool;
        final String url;
        volatile boolean ready;
        /** Why it isn't, as far as the last try has told. */
        volatile RuntimeException failure;

        Entry(Shard shard, HikariDataSource pool, String url) {
            this.shard = shard;
            this.pool = pool;
            this.url = url;
            this.failure = new ShardNotReady(shard.index());
        }
    }

    public Shards(CounterProperties properties, NetworkTime time, InstantSource clock, MeterRegistry meters,
                  ObjectProvider<ShardPreparation> preparations) {
        this.database = properties.database();
        this.partitions = properties.topics().partitions();
        int count = database.urls().size();
        this.identity = new Identity(count, partitions, time.zone().getId());
        this.preparations = preparations.orderedStream().toList();
        for (var url : database.urls()) {
            var pool = new HikariDataSource(config(url.strip(), meters));
            entries.add(new Entry(new Shard(entries.size(), count, partitions, time, clock, pool), pool, url.strip()));
        }
    }

    private HikariConfig config(String url, MeterRegistry meters) {
        var config = new HikariConfig();
        config.setPoolName("shard-" + entries.size());
        config.setMetricRegistry(meters);
        config.setJdbcUrl(url);
        config.setUsername(database.username());
        config.setPassword(database.password());
        config.setMaximumPoolSize(database.poolSize());
        config.setInitializationFailTimeout(-1);                          // it starts without its databases
        config.setConnectionTimeout(database.connectionTimeout().toMillis());
        config.setValidationTimeout(database.connectionTimeout().toMillis() / 2);
        // An instance that is frozen in the middle of a transaction holds the window's lock no longer than this.
        config.setConnectionInitSql("SET idle_in_transaction_session_timeout = '15s'");
        config.addDataSourceProperty("connectTimeout", seconds(database.connectionTimeout().toSeconds()));
        config.addDataSourceProperty("loginTimeout", seconds(database.connectionTimeout().toSeconds()));
        config.addDataSourceProperty("socketTimeout", seconds(database.socketTimeout().toSeconds()));
        config.addDataSourceProperty("tcpKeepAlive", "true");
        config.addDataSourceProperty("logServerErrorDetail", "false");     // it quotes the row, with the desk's key
        return config;
    }

    /** The driver takes 0 for "for ever". */
    private static String seconds(long seconds) {
        return String.valueOf(Math.max(1, seconds));
    }

    /** All of them, in order. @throws ShardNotReady if one isn't ready */
    public List<Shard> all() {
        return entries.stream().map(Shards::ready).toList();
    }

    /** The one on which this partition is counted. @throws ShardNotReady if it isn't ready */
    public Shard of(int partition) {
        return ready(entries.get(partition % entries.size()));
    }

    private static Shard ready(Entry entry) {
        if (!entry.ready) {
            throw new ShardNotReady(entry.shard.index());
        }
        return entry.shard;
    }

    /**
     * For the log: which shards take no connection or aren't ready, and why. Asked side by side, over connections of their own: those
     * of the pools are left to the counting.
     */
    public Map<String, Throwable> unanswered() {
        var asked = entries.stream().map(entry -> CompletableFuture.supplyAsync(() -> problem(entry), threads)).toList();
        var unanswered = new LinkedHashMap<String, Throwable>();
        for (int i = 0; i < asked.size(); i++) {
            var shard = entries.get(i).shard.toString();
            asked.get(i).join().ifPresent(problem -> unanswered.put(shard, problem));
        }
        return unanswered;
    }

    private Optional<Throwable> problem(Entry entry) {
        try (var _ = forMigrating(entry.url).getConnection()) {
            return entry.ready ? Optional.empty() : Optional.of(entry.failure);
        } catch (SQLException e) {
            return Optional.of(e);
        }
    }

    /** Why counting can't begin, whatever is tried: something found after the start that would have prevented it. Null: nothing. */
    public String refusal() {
        return refusal;
    }

    /** Tries each shard once. What can't be reached yet is left to the background. */
    @Override
    public void start() {
        running = true;
        prepareAll();
        if (!allReady()) {
            Thread.ofVirtual().name("shards").start(this::prepareTheRest);
        }
    }

    private void prepareTheRest() {
        try {
            while (!allReady() && !stopped.await(1, TimeUnit.SECONDS)) {
                prepareAll();
            }
        } catch (CannotCount e) {
            refusal = e.getMessage();
            log.error("nothing is counted: {}", e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean allReady() {
        return entries.stream().allMatch(entry -> entry.ready);
    }

    /** Side by side, so that four that don't answer take no longer than one. */
    private void prepareAll() {
        var all = entries.stream().filter(entry -> !entry.ready)
                .map(entry -> CompletableFuture.runAsync(() -> prepare(entry), threads)).toList();
        try {
            CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).join();
        } catch (CompletionException e) {
            throw e.getCause() instanceof CannotCount cause ? cause : e;
        }
    }

    private void prepare(Entry entry) {
        try {
            Flyway.configure().dataSource(forMigrating(entry.url)).locations("classpath:db/counter").load().migrate();
            identity.check(entry.shard);
            preparations.forEach(preparation -> preparation.prepare(entry.shard));
            entry.ready = true;
        } catch (CannotCount e) {
            throw e;
        } catch (RuntimeException e) {
            entry.failure = e;
        }
    }

    /** Connections of its own: a step of a migration may take longer than the pool waits for an answer. */
    private DataSource forMigrating(String url) {
        var source = new PGSimpleDataSource();
        source.setURL(url);
        source.setUser(database.username());
        source.setPassword(database.password());
        source.setConnectTimeout((int) Math.max(1, database.connectionTimeout().toSeconds()));
        source.setLoginTimeout((int) Math.max(1, database.connectionTimeout().toSeconds()));
        source.setSocketTimeout(60);
        source.setLogServerErrorDetail(false);
        return source;
    }

    @Override
    public void stop() {
        running = false;
        stopped.countDown();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Before everything that uses them, so that they are stopped after it. */
    @Override
    public int getPhase() {
        return 0;
    }

    @Override
    public void destroy() {
        stopped.countDown();
        threads.shutdown();
        entries.forEach(entry -> entry.pool.close());
    }
}
