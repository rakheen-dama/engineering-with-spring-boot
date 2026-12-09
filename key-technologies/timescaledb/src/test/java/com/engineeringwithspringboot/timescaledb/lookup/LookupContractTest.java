package com.engineeringwithspringboot.timescaledb.lookup;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.timescaledb.TimescaleIntegrationTest;
import com.engineeringwithspringboot.timescaledb.db.Columnstore;
import com.engineeringwithspringboot.timescaledb.db.Explain;
import com.engineeringwithspringboot.timescaledb.db.Timescale;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 4: finding one request decompresses the batch that holds it, not every batch of the day. */
@TimescaleIntegrationTest
public abstract class LookupContractTest {

    static final int HOSTS = 6;
    static final int DAYS = 2;
    /** The batch that holds it, plus at most two bloom false positives. */
    static final long MAX_BATCHES = 3;

    @Autowired Map<String, RequestLookup> strategies;
    @Autowired Fleet fleet;
    @Autowired Columnstore columnstore;
    @Autowired Timescale timescale;
    @Autowired Explain explain;
    @Autowired JdbcClient jdbc;

    protected abstract String strategy();

    RequestLookup lookup() {
        return strategies.get(strategy());
    }

    final java.time.OffsetDateTime servedAt = Fleet.START.plusDays(1).plusHours(5);
    final java.time.OffsetDateTime dayFrom = Fleet.START.plusDays(1);
    final java.time.OffsetDateTime dayTo = Fleet.START.plusDays(2);

    @BeforeEach
    void twoSealedDays() {
        fleet.loadRequests(lookup().table(), Fleet.START, Fleet.START.plusDays(DAYS), Duration.ofSeconds(10), HOSTS);
        columnstore.convert(lookup().table(), Fleet.START.plusDays(DAYS));
    }

    @Test
    void findsTheRequest() {
        var id = fleet.requestId(servedAt, 3);

        var hosts = explain.statement(lookup().byId(id, dayFrom, dayTo)).query((rs, n) -> rs.getString("host")).list();

        assertThat(hosts).containsExactly("host-03");
    }

    @Test
    void decompressesOnlyTheBatchThatHoldsIt() {
        var id = fleet.requestId(servedAt, 3);

        var plan = explain.plan(lookup().byId(id, dayFrom, dayTo));
        long batches = plan.rowsReturned(timescale.compressedChunks(lookup().table()));

        assertThat(plan.rowsReturned(timescale.chunks(lookup().table()))).as("rows found, plan: %s", plan).isEqualTo(1);
        // At least 1: a plan that never reached the compressed chunk would decompress 0 and pass otherwise.
        assertThat(batches).as("batches decompressed, plan: %s", plan).isBetween(1L, MAX_BATCHES);
    }
}
