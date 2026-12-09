package com.engineeringwithspringboot.timescaledb.db;

import java.time.OffsetDateTime;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Converts a hypertable's old chunks to the columnstore: what a columnstore policy's job does on its schedule. */
@Component("columnstoreConversion") // "columnstore" is episode 2's strategy
public class Columnstore {

    private final JdbcClient jdbc;

    Columnstore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Every chunk whose whole range is older than {@code olderThan}, one at a time. Returns how many. */
    public int convert(String hypertable, OffsetDateTime olderThan) {
        var chunks = jdbc.sql("SELECT c::text FROM show_chunks(?::regclass, older_than => ?) AS c")
                .param(hypertable).param(olderThan).query(String.class).list();
        for (var chunk : chunks) {
            jdbc.sql("CALL convert_to_columnstore(?::regclass)").param(chunk).update();
        }
        return chunks.size();
    }
}
