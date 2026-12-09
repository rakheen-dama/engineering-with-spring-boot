package com.engineeringwithspringboot.postgres.connections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.postgres.PostgresIntegrationTest;
import com.engineeringwithspringboot.postgres.Race;
import com.engineeringwithspringboot.postgres.db.SqlStates;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import org.awaitility.core.ConditionTimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;

/**
 * Episode 7b: four app instances, each with the pool episode 7 recommends (10 connections, kept open), as the
 * role {@code app}, against {@code max_connections = 30}. While they serve a burst (10 queries of 200 ms each
 * per instance), a superuser connection samples how many Postgres processes serve role {@code app}.
 */
@PostgresIntegrationTest
public abstract class InstancesContractTest {

    static final int INSTANCES = 4;
    static final int POOL_SIZE = 10;
    /** PgBouncer's default_pool_size (docker/pgbouncer.ini): what Postgres should have to serve, however many instances there are. */
    static final int SERVER_PROCESSES = 10;

    @Autowired JdbcConnectionDetails database;

    /** Where the instances' pools connect: Postgres itself, or PgBouncer. */
    protected abstract String jdbcUrl();

    @Test
    void everyInstanceGetsItsPoolAndPostgresServesThemWithFewProcesses() throws Exception {
        var instances = new ArrayList<HikariDataSource>();
        var refusals = new ConcurrentHashMap<String, LongAdder>();
        var peak = new AtomicLong();
        var running = new AtomicBoolean(true);
        var samplerFailure = new AtomicReference<SQLException>();
        try (var sampler = DriverManager.getConnection(database.getJdbcUrl(), database.getUsername(), database.getPassword());
             var count = sampler.prepareStatement("SELECT count(*) FROM pg_stat_activity WHERE usename = 'app'")) {
            for (int i = 0; i < INSTANCES; i++) instances.add(instance(i));
            var sampling = Thread.ofVirtual().start(() -> {
                while (running.get()) {
                    try (var rows = count.executeQuery()) {
                        rows.next();
                        peak.accumulateAndGet(rows.getLong(1), Math::max);
                    } catch (SQLException e) {
                        samplerFailure.set(e);
                        return;
                    }
                }
            });

            Race.run(INSTANCES * POOL_SIZE, request -> {
                try (var connection = instances.get(request % INSTANCES).getConnection()) {
                    connection.createStatement().execute("SELECT pg_sleep(0.2)");
                } catch (SQLException e) {
                    refusals.computeIfAbsent(String.valueOf(SqlStates.of(e)), _ -> new LongAdder()).increment();
                }
            });
            long held = connectionsHeld(instances);
            running.set(false);
            sampling.join();
            // A sampler that died early would leave a partial peak behind, and the bound below would pass on it.
            if (samplerFailure.get() != null) throw new AssertionError("pg_stat_activity sampling failed", samplerFailure.get());

            assertThat(refusals).as("requests refused, by SQLSTATE").isEmpty();
            assertThat(held).as("connections the %d instances' pools hold (each wants %d); peak Postgres processes for role app: %d",
                            INSTANCES, POOL_SIZE, peak.get())
                    .isEqualTo((long) INSTANCES * POOL_SIZE);
            assertThat(peak.get()).as("peak Postgres processes serving role app (pg_stat_activity)")
                    .isBetween(1L, (long) SERVER_PROCESSES);
        } finally {
            running.set(false);
            instances.forEach(HikariDataSource::close);
        }
    }

    /** One app instance's pool: ten connections, opened up front and kept (Hikari's default). */
    private HikariDataSource instance(int i) {
        var config = new HikariConfig();
        config.setJdbcUrl(jdbcUrl());
        config.setUsername("app");
        config.setPassword("app");
        config.setMaximumPoolSize(POOL_SIZE);
        config.setMinimumIdle(POOL_SIZE);
        config.setConnectionTimeout(5_000);
        config.setPoolName("instance-" + i);
        return new HikariDataSource(config);
    }

    /** Hikari keeps trying to fill each pool; give it a few seconds, then count. */
    private static long connectionsHeld(List<HikariDataSource> instances) {
        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> total(instances) == (long) INSTANCES * POOL_SIZE);
        } catch (ConditionTimeoutException stillShort) {
            // reported by the assertion
        }
        return total(instances);
    }

    private static long total(List<HikariDataSource> instances) {
        return instances.stream().mapToLong(pool -> pool.getHikariPoolMXBean().getTotalConnections()).sum();
    }
}
