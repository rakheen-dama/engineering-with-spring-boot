package com.engineeringwithspringboot.timescaledb.storage;

import java.time.OffsetDateTime;
import org.springframework.stereotype.Component;

/**
 * ❌ A hypertable left as rows. Time partitioning is there, but every sample still costs a heap tuple (a 24-byte
 * header, the timestamp, the host name, the double) and an entry in each index, years after anyone last wrote it.
 */
@Component("rowstore")
class RowstoreChunks implements Storage {

    @Override
    public String table() {
        return "cpu_rowstore";
    }

    @Override
    public void seal(OffsetDateTime olderThan) {
        // Nothing to do: the rows stay as they were written.
    }
}
