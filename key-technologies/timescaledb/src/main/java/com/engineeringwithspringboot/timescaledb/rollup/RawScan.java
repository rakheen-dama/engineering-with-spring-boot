package com.engineeringwithspringboot.timescaledb.rollup;

import com.engineeringwithspringboot.timescaledb.db.Query;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Component;

/** ❌ Every chart load reads every raw sample in the range: 360 per host-hour at 10 s, for an answer of one. */
@Component("raw-scan")
class RawScan implements Dashboard {

    @Override
    public Query hourly(OffsetDateTime from, OffsetDateTime to) {
        return Query.of("""
                SELECT time_bucket('1 hour', time) AS bucket, host, avg(usage) AS usage
                FROM cpu_dash WHERE time >= ? AND time < ?
                GROUP BY 1, host ORDER BY 1, host
                """, from, to);
    }
}
