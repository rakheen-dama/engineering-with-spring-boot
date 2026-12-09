package com.engineeringwithspringboot.timescaledb.lookup;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.timescaledb.TimescaleIntegrationTest;
import com.engineeringwithspringboot.timescaledb.db.Columnstore;
import com.engineeringwithspringboot.timescaledb.db.Explain;
import com.engineeringwithspringboot.timescaledb.db.Query;
import com.engineeringwithspringboot.timescaledb.db.Timescale;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 4, block metadata: each batch stores its first and last timestamp, so a one-hour query on one host
 * decompresses the one or two batches that overlap the hour, out of the host's nine for the day.
 */
@TimescaleIntegrationTest
class MinMaxPruningTest {

    @Autowired Fleet fleet;
    @Autowired Columnstore columnstore;
    @Autowired Timescale timescale;
    @Autowired Explain explain;

    @Test
    void anHourOfOneHostDecompressesTheBatchesOverlappingIt() {
        fleet.loadRequests("requests_by_host", Fleet.START, Fleet.START.plusDays(1), Duration.ofSeconds(10), 6);
        columnstore.convert("requests_by_host", Fleet.START.plusDays(1));
        var from = Fleet.START.plusHours(5);

        var plan = explain.plan(Query.of("""
                SELECT avg(latency_ms) FROM requests_by_host WHERE host = 'host-03' AND time >= ? AND time < ?
                """, from, from.plusHours(1)));

        assertThat(plan.rowsReturned(timescale.compressedChunks("requests_by_host")))
                .as("batches decompressed, plan: %s", plan).isLessThanOrEqualTo(2);
        assertThat(plan.rowsRead(timescale.chunks("requests_by_host"))).as("samples looked at, plan: %s", plan)
                .isLessThanOrEqualTo(2_000);
    }
}
