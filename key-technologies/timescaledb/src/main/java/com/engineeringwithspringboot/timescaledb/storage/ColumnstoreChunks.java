package com.engineeringwithspringboot.timescaledb.storage;

import com.engineeringwithspringboot.timescaledb.db.Columnstore;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Component;

/**
 * Old chunks become columns: per host (segmentby), batches of up to 1,000 samples sorted by time (orderby). In a
 * batch the timestamps are stored as delta-of-delta (a steady 10 s interval is a run of zeros) and the doubles
 * with Gorilla's XOR encoding, each column compressed on its own.
 */
@Component("columnstore")
class ColumnstoreChunks implements Storage {

    private final Columnstore columnstore;

    ColumnstoreChunks(Columnstore columnstore) {
        this.columnstore = columnstore;
    }

    @Override
    public String table() {
        return "cpu_columnstore";
    }

    @Override
    public void seal(OffsetDateTime olderThan) {
        columnstore.convert(table(), olderThan);
    }
}
