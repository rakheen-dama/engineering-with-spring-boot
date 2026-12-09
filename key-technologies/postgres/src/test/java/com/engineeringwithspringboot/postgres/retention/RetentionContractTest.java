package com.engineeringwithspringboot.postgres.retention;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.postgres.PostgresIntegrationTest;
import java.time.YearMonth;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@PostgresIntegrationTest
public abstract class RetentionContractTest {

    static final YearMonth KEEP_FROM = EventsData.FIRST.plusMonths(1);
    /** A catalog change, not 20,000 row changes. */
    static final long MAX_WAL_BYTES = 64 * 1024;

    @Autowired Map<String, Retention> strategies;
    @Autowired EventsData data;
    @Autowired JdbcClient jdbc;

    protected abstract String strategy();

    Retention retention() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void sixMonths() {
        data.reset();
    }

    @Test
    void theOldestMonthIsGoneAndTheRestStays() {
        retention().removeBefore(KEEP_FROM);

        assertThat(count("created_at < '2026-02-01 00:00+00'")).isZero();
        assertThat(count("true")).isEqualTo((EventsData.MONTHS - 1L) * EventsData.PER_MONTH);
    }

    @Test
    void costsACatalogChangeNotARowChangePerEvent() {
        long before = walPosition();
        retention().removeBefore(KEEP_FROM);
        long walBytes = walPosition() - before;

        assertThat(walBytes).as("WAL bytes written to remove a month").isLessThan(MAX_WAL_BYTES);
    }

    @Test
    void givesTheMonthsDiskSpaceBack() {
        long before = RetentionController.size(jdbc, retention().table());
        retention().removeBefore(KEEP_FROM);
        long after = RetentionController.size(jdbc, retention().table());

        assertThat(before).as("bytes on disk before").isGreaterThan(10_000_000);
        // One month of six: at least a sixth of the bytes (table and index) should be gone, give or take a page.
        assertThat(after).as("bytes on disk for %s and its index, before: %d", retention().table(), before)
                .isLessThanOrEqualTo(before - before / EventsData.MONTHS + 64 * 1024);
    }

    private long count(String where) {
        return jdbc.sql("SELECT count(*) FROM " + retention().table() + " WHERE " + where).query(Long.class).single();
    }

    private long walPosition() {
        return jdbc.sql("SELECT pg_wal_lsn_diff(pg_current_wal_insert_lsn(), '0/0')::bigint").query(Long.class).single();
    }
}
