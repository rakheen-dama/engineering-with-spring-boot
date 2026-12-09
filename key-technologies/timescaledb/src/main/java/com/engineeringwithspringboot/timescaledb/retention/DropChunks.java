package com.engineeringwithspringboot.timescaledb.retention;

import com.engineeringwithspringboot.timescaledb.db.Retention;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Component;

/**
 * One-day chunks, dropped whole: each is a table, so dropping one unlinks its files and its indexes'. No row is
 * read, and the WAL records only catalog changes. This is what {@code add_retention_policy} schedules.
 */
@Component("drop-chunks")
class DropChunks implements Expiry {

    private final Retention retention;

    DropChunks(Retention retention) {
        this.retention = retention;
    }

    @Override
    public String table() {
        return "cpu_drop";
    }

    @Override
    public void expire(OffsetDateTime cutoff) {
        retention.dropChunks(table(), cutoff);
    }
}
