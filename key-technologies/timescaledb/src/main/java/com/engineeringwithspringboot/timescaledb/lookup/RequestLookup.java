package com.engineeringwithspringboot.timescaledb.lookup;

import com.engineeringwithspringboot.timescaledb.db.Query;
import java.time.OffsetDateTime;

/** Episode 4: find one request by its id in a day of columnstore chunks. */
public interface RequestLookup {

    String table();

    default Query byId(String requestId, OffsetDateTime from, OffsetDateTime to) {
        return Query.of("""
                SELECT time, host, request_id, latency_ms FROM %s
                WHERE request_id = ? AND time >= ? AND time < ?
                """.formatted(table()), requestId, from, to);
    }
}
