package com.engineeringwithspringboot.timescaledb.retention;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.timescaledb.TimescaleIntegrationTest;
import com.engineeringwithspringboot.timescaledb.db.Timescale;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 7: fourteen days loaded, seven kept. */
@TimescaleIntegrationTest
public abstract class RetentionContractTest {

    static final int HOSTS = 8;
    static final long SAMPLES_PER_DAY = 1440L * HOSTS;
    static final OffsetDateTime CUTOFF = Fleet.START.plusDays(7);
    /** Catalog changes for a handful of chunks, not a WAL record per expired sample. */
    static final long MAX_WAL_BYTES = 256 * 1024;

    @Autowired Map<String, Expiry> strategies;
    @Autowired Fleet fleet;
    @Autowired Timescale timescale;
    @Autowired JdbcClient jdbc;

    protected abstract String strategy();

    Expiry expiry() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void fourteenDays() {
        fleet.load(expiry().table(), Fleet.START, Fleet.START.plusDays(14), Duration.ofMinutes(1), HOSTS, Fleet.Agent.STEADY);
    }

    @Test
    void keepsTheWeekAndAtMostOneChunkMore() {
        expiry().expire(CUTOFF);

        assertThat(count("time >= ?")).as("samples in the kept week").isEqualTo(7 * SAMPLES_PER_DAY);
        // Retention drops whole chunks, so it is as fine as the chunk. A day's chunk is what this module accepts.
        assertThat(count("time < ?")).as("samples older than the cut-off, chunks: %s", timescale.chunks(expiry().table()))
                .isLessThanOrEqualTo(SAMPLES_PER_DAY);
    }

    @Test
    void costsCatalogChangesNotARowChangePerSample() {
        long before = timescale.walPosition();
        expiry().expire(CUTOFF);
        long walBytes = timescale.walPosition() - before;

        assertThat(walBytes).as("WAL bytes written to expire the week").isLessThan(MAX_WAL_BYTES);
    }

    @Test
    void givesTheWeeksDiskSpaceBack() {
        long before = timescale.size(expiry().table());
        expiry().expire(CUTOFF);
        long after = timescale.size(expiry().table());

        // Half the samples are gone, so half the bytes (table and indexes) should be, give or take a page or two.
        assertThat(after).as("bytes on disk, before: %d", before).isLessThanOrEqualTo(before / 2 + 64 * 1024);
    }

    private long count(String where) {
        return jdbc.sql("SELECT count(*) FROM " + expiry().table() + " WHERE " + where)
                .param(CUTOFF).query(Long.class).single();
    }
}
