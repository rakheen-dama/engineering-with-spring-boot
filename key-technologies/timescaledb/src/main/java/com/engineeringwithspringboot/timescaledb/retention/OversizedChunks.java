package com.engineeringwithspringboot.timescaledb.retention;

import com.engineeringwithspringboot.timescaledb.db.Retention;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Component;

/**
 * ❌ The right call on the wrong layout: 30-day chunks (V5__retention.sql). The fourteen days loaded share one chunk
 * with this week, so drop_chunks finds nothing entirely older than the cut-off. Retention is as coarse as the chunk.
 */
@Component("oversized-chunks")
class OversizedChunks implements Expiry {

    private final Retention retention;

    OversizedChunks(Retention retention) {
        this.retention = retention;
    }

    @Override
    public String table() {
        return "cpu_month_chunks";
    }

    @Override
    public void expire(OffsetDateTime cutoff) {
        retention.dropChunks(table(), cutoff);
    }
}
