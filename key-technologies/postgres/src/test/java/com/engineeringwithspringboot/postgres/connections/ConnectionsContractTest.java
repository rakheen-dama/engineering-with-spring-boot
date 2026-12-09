package com.engineeringwithspringboot.postgres.connections;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.postgres.PostgresIntegrationTest;
import com.engineeringwithspringboot.postgres.Race;
import com.engineeringwithspringboot.postgres.db.SqlStates;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;

/**
 * 150 requests at once, each running a 200 ms query, against {@code max_connections = 30}. While they run, a
 * separate connection samples {@code pg_stat_activity}: how many server processes serve this role (episode 7b's
 * PgBouncer keeps idle server connections of its own, as role {@code app}; those are not this episode's).
 */
@PostgresIntegrationTest
public abstract class ConnectionsContractTest {

    static final int REQUESTS = 150;
    static final int POOL_SIZE = 10;

    @Autowired Map<String, Connections> strategies;
    @Autowired JdbcConnectionDetails database;

    protected abstract String strategy();

    @Test
    void everyRequestIsServedByABoundedNumberOfServerProcesses() throws Exception {
        var refusals = new ConcurrentHashMap<String, LongAdder>();
        var peak = new AtomicLong();
        var running = new AtomicBoolean(true);
        var samplerFailure = new AtomicReference<SQLException>();

        try (var sampler = DriverManager.getConnection(database.getJdbcUrl(), database.getUsername(), database.getPassword());
             var count = sampler.prepareStatement("""
                     SELECT count(*) FROM pg_stat_activity
                     WHERE backend_type = 'client backend' AND datname = current_database()
                       AND usename = current_user AND pid <> pg_backend_pid()
                     """)) {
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

            Race.run(REQUESTS, _ -> {
                try {
                    strategies.get(strategy()).with(connection -> connection.createStatement().execute("SELECT pg_sleep(0.2)"));
                } catch (SQLException e) {
                    refusals.computeIfAbsent(String.valueOf(SqlStates.of(e)), _ -> new LongAdder()).increment();
                }
            });
            running.set(false);
            sampling.join();
            // A sampler that died early would leave a partial peak behind, and the bound below would pass on it.
            if (samplerFailure.get() != null) throw new AssertionError("pg_stat_activity sampling failed", samplerFailure.get());
        }

        assertThat(refusals).as("requests Postgres refused, by SQLSTATE (peak client processes: %d)", peak.get()).isEmpty();
        assertThat(peak.get()).as("peak client server processes (pg_stat_activity)").isBetween(1L, (long) POOL_SIZE);
    }
}
