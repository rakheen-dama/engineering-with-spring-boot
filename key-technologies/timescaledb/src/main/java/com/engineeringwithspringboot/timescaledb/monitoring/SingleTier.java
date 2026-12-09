package com.engineeringwithspringboot.timescaledb.monitoring;

import com.engineeringwithspringboot.timescaledb.db.Columnstore;
import com.engineeringwithspringboot.timescaledb.db.Query;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * ❌ The requirement taken literally: 10-second samples kept for a year, compressed after a day. Storage is
 * cheap enough; reading is not. A month's chart reads every sample of the month, 8,640 per host per day, to
 * draw 24 points.
 */
@Component("single-tier")
class SingleTier implements Monitoring {

    private final Columnstore columnstore;
    private final JdbcClient jdbc;

    SingleTier(Columnstore columnstore, JdbcClient jdbc) {
        this.columnstore = columnstore;
        this.jdbc = jdbc;
    }

    @Override
    public String raw() {
        return "mon_single";
    }

    @Override
    public List<String> tables() {
        return List.of("mon_single");
    }

    @Override
    public void clear() {
        jdbc.sql("TRUNCATE mon_single").update();
    }

    @Override
    public Query chart(OffsetDateTime from, OffsetDateTime to) {
        return Query.of("""
                SELECT time_bucket(?::interval, time) AS bucket, host, avg(usage) AS usage
                FROM mon_single WHERE time >= ? AND time < ?
                GROUP BY 1, host ORDER BY 1, host
                """, Monitoring.resolution(from, to).toSeconds() + " seconds", from, to);
    }

    @Override
    public void maintain(OffsetDateTime now) {
        columnstore.convert("mon_single", now.minusDays(1));
        // Retention after a year: nothing to drop in a month.
    }

    @Override
    public List<String> policies() {
        return List.of(
                "CALL add_columnstore_policy('mon_single', after => INTERVAL '1 day', if_not_exists => true)",
                "SELECT add_retention_policy('mon_single', drop_after => INTERVAL '365 days', if_not_exists => true)");
    }
}
