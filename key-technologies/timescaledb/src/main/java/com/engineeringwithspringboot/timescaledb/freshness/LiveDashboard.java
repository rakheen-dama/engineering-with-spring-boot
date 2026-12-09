package com.engineeringwithspringboot.timescaledb.freshness;

import com.engineeringwithspringboot.timescaledb.db.Query;
import java.time.OffsetDateTime;

/** Episode 6: the per-minute chart of the last few minutes. Both read a rollup; only its view differs. */
public interface LiveDashboard {

    /** The continuous aggregate (V4__rollups.sql). */
    String view();

    default Query perMinute(OffsetDateTime from, OffsetDateTime to) {
        return Query.of("""
                SELECT bucket, host, sum / samples AS usage
                FROM %s WHERE bucket >= ? AND bucket < ?
                ORDER BY bucket, host
                """.formatted(view()), from, to);
    }
}
