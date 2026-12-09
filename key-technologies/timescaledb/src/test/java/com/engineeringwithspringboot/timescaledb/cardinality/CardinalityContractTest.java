package com.engineeringwithspringboot.timescaledb.cardinality;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.timescaledb.TimescaleIntegrationTest;
import com.engineeringwithspringboot.timescaledb.db.Columnstore;
import com.engineeringwithspringboot.timescaledb.db.Timescale;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Episode 3: the segment is the series. Few segments make full batches; a unique value makes one-row batches. */
@TimescaleIntegrationTest
public abstract class CardinalityContractTest {

    static final int HOSTS = 6;
    static final int DAYS = 2;
    /** TimescaleDB fills a batch up to 1,000 rows. A tenth of that is the least a sensible layout gets. */
    static final double MIN_ROWS_PER_BATCH = 100;

    @Autowired Map<String, RequestLayout> strategies;
    @Autowired Fleet fleet;
    @Autowired Columnstore columnstore;
    @Autowired Timescale timescale;

    long rowBytes;

    protected abstract String strategy();

    String table() {
        return strategies.get(strategy()).table();
    }

    @BeforeEach
    void twoSealedDays() {
        fleet.loadRequests(table(), Fleet.START, Fleet.START.plusDays(DAYS), Duration.ofSeconds(10), HOSTS);
        rowBytes = timescale.size(table());
        columnstore.convert(table(), Fleet.START.plusDays(DAYS));
    }

    @Test
    void batchesFillUp() {
        var batches = timescale.batches(table());

        assertThat(batches.rows()).isEqualTo(DAYS * 8640L * HOSTS);
        assertThat(batches.rowsPerBatch()).as("rows per batch, %s", batches).isGreaterThanOrEqualTo(MIN_ROWS_PER_BATCH);
    }

    @Test
    void theColumnstoreTakesLessSpaceThanTheRowsItReplaced() {
        long columnBytes = timescale.size(table());

        assertThat(columnBytes).as("bytes as columns, vs %d bytes as rows", rowBytes).isLessThan(rowBytes);
    }
}
