package com.engineeringwithspringboot.timescaledb.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

class TieredTest extends MonitoringContractTest {

    @Override
    protected String strategy() {
        return "tiered";
    }

    /**
     * The month is charted from the rollups: the raw tier holds exactly the last two days. The replay ends at
     * midnight and the chunks are days, so the oldest sample is the first of the day two days back.
     */
    @Test
    void rawSamplesAreKeptTwoDays() {
        var oldest = jdbc.sql("SELECT min(time) FROM mon_raw").query(OffsetDateTime.class).single();

        assertThat(oldest.toInstant()).isEqualTo(now.minus(Duration.ofDays(2)).toInstant());
    }

    /** Retention drops whole chunks, so this holds only because mon_1m has one-day chunks (V7__rollup_chunks.sql). */
    @Test
    void perMinuteRollupsAreKeptFourteenDays() {
        var oldest = jdbc.sql("SELECT min(bucket) FROM mon_1m").query(OffsetDateTime.class).single();

        assertThat(oldest.toInstant()).isEqualTo(now.minus(Duration.ofDays(14)).toInstant());
    }
}
