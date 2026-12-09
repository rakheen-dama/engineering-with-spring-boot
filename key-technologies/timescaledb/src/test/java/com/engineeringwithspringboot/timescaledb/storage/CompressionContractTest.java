package com.engineeringwithspringboot.timescaledb.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.timescaledb.TimescaleIntegrationTest;
import com.engineeringwithspringboot.timescaledb.db.Timescale;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import com.engineeringwithspringboot.timescaledb.support.Truth;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 2: a sealed sample costs less than its raw bytes, and reads back the same. */
@TimescaleIntegrationTest
public abstract class CompressionContractTest {

    static final Duration EVERY = Duration.ofSeconds(10);
    static final int HOSTS = 8;
    static final int DAYS = 3;
    /** A sample's payload: an 8-byte timestamp and an 8-byte double, before any storage overhead. */
    static final double RAW_BYTES_PER_SAMPLE = 16;

    @Autowired Map<String, Storage> strategies;
    @Autowired Fleet fleet;
    @Autowired Timescale timescale;
    @Autowired JdbcClient jdbc;

    protected abstract String strategy();

    Storage storage() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void threeSealedDays() {
        fleet.load(storage().table(), Fleet.START, Fleet.START.plusDays(DAYS), EVERY, HOSTS, Fleet.Agent.STEADY);
        storage().seal(Fleet.START.plusDays(DAYS));
    }

    @Test
    void aSampleCostsLessOnDiskThanItsRawBytes() {
        long samples = timescale.rows(storage().table());
        long bytes = timescale.size(storage().table());

        assertThat(samples).isEqualTo(DAYS * 8640L * HOSTS);
        assertThat((double) bytes / samples)
                .as("bytes on disk per sample (hypertable_size %d / %d samples)", bytes, samples)
                .isLessThan(RAW_BYTES_PER_SAMPLE);
    }

    @Test
    void sealedSamplesReadBackTheSame() {
        var from = Fleet.START.plusHours(10);
        var to = Fleet.START.plusHours(40);
        var expected = Truth.averages(jdbc, from, to, EVERY, HOSTS, Fleet.Agent.STEADY, null);

        var actual = new LinkedHashMap<String, Double>();
        jdbc.sql("SELECT host, avg(usage) AS usage FROM %s WHERE time >= ? AND time < ? GROUP BY host"
                        .formatted(storage().table()))
                .param(from).param(to)
                .query(rs -> {
                    actual.put(rs.getString("host"), rs.getDouble("usage"));
                });

        assertThat(expected).hasSize(HOSTS);
        assertThat(actual).hasSize(HOSTS);
        expected.forEach((host, usage) -> assertThat(actual.get(host)).as(host).isCloseTo(usage, within(1e-9)));
    }
}
