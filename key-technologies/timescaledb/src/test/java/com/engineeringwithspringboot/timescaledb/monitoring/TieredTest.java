package com.engineeringwithspringboot.timescaledb.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TieredTest extends MonitoringContractTest {

    @Override
    protected String strategy() {
        return "tiered";
    }

    /** The month is charted from the rollups: the raw tier holds the last two days only. */
    @Test
    void rawSamplesAreKeptTwoDays() {
        var oldest = jdbc.sql("SELECT min(time) FROM mon_raw").query(java.time.OffsetDateTime.class).single();

        assertThat(oldest.toInstant()).isAfterOrEqualTo(now.minus(Tiered.RAW_KEPT).toInstant());
    }

    /** Retention drops whole chunks, so this holds only because mon_1m has one-day chunks (V7__rollup_chunks.sql). */
    @Test
    void perMinuteRollupsAreKeptFourteenDays() {
        var oldest = jdbc.sql("SELECT min(bucket) FROM mon_1m").query(java.time.OffsetDateTime.class).single();

        assertThat(oldest.toInstant()).isEqualTo(now.minus(Tiered.MINUTES_KEPT).toInstant());
    }
}
