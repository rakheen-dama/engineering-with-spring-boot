package com.engineeringwithspringboot.timescaledb.monitoring;

import com.engineeringwithspringboot.timescaledb.db.Columnstore;
import com.engineeringwithspringboot.timescaledb.db.Query;
import com.engineeringwithspringboot.timescaledb.db.Retention;
import com.engineeringwithspringboot.timescaledb.db.Rollups;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The requirement negotiated into tiers: raw 10-second samples for 2 days, per-minute rollups for 14, hourly
 * rollups for good. A chart reads the tier at its resolution. The refresh window (2 days) never reaches past the
 * raw retention (2 days), or a refresh would erase rollups of expired samples (episode 8).
 */
@Component("tiered")
class Tiered implements Monitoring {

    static final Duration RAW_KEPT = Duration.ofDays(2);
    static final Duration MINUTES_KEPT = Duration.ofDays(14);

    private final Columnstore columnstore;
    private final Rollups rollups;
    private final Retention retention;
    private final JdbcClient jdbc;

    Tiered(Columnstore columnstore, Rollups rollups, Retention retention, JdbcClient jdbc) {
        this.columnstore = columnstore;
        this.rollups = rollups;
        this.retention = retention;
        this.jdbc = jdbc;
    }

    @Override
    public String raw() {
        return "mon_raw";
    }

    @Override
    public List<String> tables() {
        return List.of("mon_raw", "mon_1m", "mon_1h");
    }

    /** With no raw rows left, a full refresh recomputes every bucket as empty: the rollups are emptied too. */
    @Override
    public void clear() {
        jdbc.sql("TRUNCATE mon_raw").update();
        rollups.refresh("mon_1m", null, null);
        rollups.refresh("mon_1h", null, null);
    }

    @Override
    public Query chart(OffsetDateTime from, OffsetDateTime to) {
        var tier = Monitoring.resolution(from, to).equals(Duration.ofMinutes(1)) ? "mon_1m" : "mon_1h";
        return Query.of("""
                SELECT bucket, host, sum / samples AS usage
                FROM %s WHERE bucket >= ? AND bucket < ?
                ORDER BY bucket, host
                """.formatted(tier), from, to);
    }

    @Override
    public void maintain(OffsetDateTime now) {
        columnstore.convert("mon_raw", now.minusDays(1));
        rollups.refresh("mon_1m", now.minus(RAW_KEPT), now);
        rollups.refresh("mon_1h", now.minus(RAW_KEPT), now);
        retention.dropChunks("mon_raw", now.minus(RAW_KEPT));
        retention.dropChunks("mon_1m", now.minus(MINUTES_KEPT));
    }

    @Override
    public List<String> policies() {
        return List.of(
                "CALL add_columnstore_policy('mon_raw', after => INTERVAL '1 day', if_not_exists => true)",
                """
                SELECT add_continuous_aggregate_policy('mon_1m', start_offset => INTERVAL '2 days',
                    end_offset => INTERVAL '1 minute', schedule_interval => INTERVAL '1 minute', if_not_exists => true)""",
                """
                SELECT add_continuous_aggregate_policy('mon_1h', start_offset => INTERVAL '2 days',
                    end_offset => INTERVAL '1 hour', schedule_interval => INTERVAL '1 hour', if_not_exists => true)""",
                "SELECT add_retention_policy('mon_raw', drop_after => INTERVAL '2 days', if_not_exists => true)",
                "SELECT add_retention_policy('mon_1m', drop_after => INTERVAL '14 days', if_not_exists => true)");
    }
}
