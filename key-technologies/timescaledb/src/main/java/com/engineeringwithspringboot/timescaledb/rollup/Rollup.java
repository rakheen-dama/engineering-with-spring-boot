package com.engineeringwithspringboot.timescaledb.rollup;

import com.engineeringwithspringboot.timescaledb.db.Query;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Component;

/**
 * One row per host-hour ({@code cpu_dash_1h}), which keeps the sum and the count of its samples, rolled up from
 * the minutes' sums and counts. Sum over count is the raw average, exactly.
 */
@Component("rollup")
class Rollup implements Dashboard {

    @Override
    public Query hourly(OffsetDateTime from, OffsetDateTime to) {
        return Query.of("""
                SELECT bucket, host, sum / samples AS usage
                FROM cpu_dash_1h WHERE bucket >= ? AND bucket < ?
                ORDER BY bucket, host
                """, from, to);
    }
}
