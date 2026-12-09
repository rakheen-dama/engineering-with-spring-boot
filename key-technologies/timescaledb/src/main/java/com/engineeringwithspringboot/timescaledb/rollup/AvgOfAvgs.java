package com.engineeringwithspringboot.timescaledb.rollup;

import com.engineeringwithspringboot.timescaledb.db.Query;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Component;

/**
 * ❌ Reads one row per host-hour, but the hour is the average of the minutes' averages ({@code cpu_dash_1h_avg}).
 * A busy minute held 2 samples and a quiet one 6, yet each counts once: the busy minutes are overweighted.
 */
@Component("avg-of-avgs")
class AvgOfAvgs implements Dashboard {

    @Override
    public Query hourly(OffsetDateTime from, OffsetDateTime to) {
        return Query.of("""
                SELECT bucket, host, avg AS usage
                FROM cpu_dash_1h_avg WHERE bucket >= ? AND bucket < ?
                ORDER BY bucket, host
                """, from, to);
    }
}
