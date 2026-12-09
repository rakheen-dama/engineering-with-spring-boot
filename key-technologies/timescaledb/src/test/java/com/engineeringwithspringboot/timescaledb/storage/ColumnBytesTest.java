package com.engineeringwithspringboot.timescaledb.storage;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.timescaledb.TimescaleIntegrationTest;
import com.engineeringwithspringboot.timescaledb.db.Columnstore;
import com.engineeringwithspringboot.timescaledb.db.Timescale;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 2: where the bytes go, column by column. Read from the compressed chunks themselves, where each row is a
 * batch and each column value is one compressed array ({@code pg_column_size} is its size on disk).
 */
@TimescaleIntegrationTest
class ColumnBytesTest {

    @Autowired Fleet fleet;
    @Autowired Columnstore columnstore;
    @Autowired Timescale timescale;
    @Autowired JdbcClient jdbc;

    record ColumnBytes(long samples, long time, long usage) {
    }

    ColumnBytes bytes;

    @BeforeEach
    void oneSealedDay() {
        fleet.load("cpu_columnstore", Fleet.START, Fleet.START.plusDays(1), Duration.ofSeconds(10), 8, Fleet.Agent.STEADY);
        columnstore.convert("cpu_columnstore", Fleet.START.plusDays(1));
        var chunk = timescale.compressedChunks("cpu_columnstore").iterator().next();
        bytes = jdbc.sql("""
                        SELECT sum(_ts_meta_count) AS samples, sum(pg_column_size(time)) AS time,
                               sum(pg_column_size(usage)) AS usage
                        FROM _timescaledb_internal.%s
                        """.formatted(chunk))
                .query(ColumnBytes.class).single();
    }

    @Test
    void aSteadyTenSecondClockCostsUnderAByteASample() {
        // Every delta is 10 s, so every delta-of-delta is 0: a run of zeros that encodes to almost nothing.
        assertThat((double) bytes.time() / bytes.samples()).as("timestamp bytes per sample, %s", bytes).isLessThan(1);
    }

    @Test
    void neighbouringValuesCostLessThanTheirEightBytes() {
        // Gorilla's XOR: consecutive readings share their sign, exponent and leading bits, so only the bits
        // that changed are written.
        assertThat((double) bytes.usage() / bytes.samples()).as("usage bytes per sample, %s", bytes).isLessThan(8);
    }
}
