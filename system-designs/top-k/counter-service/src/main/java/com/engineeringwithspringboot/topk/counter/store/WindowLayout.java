package com.engineeringwithspringboot.topk.counter.store;

import com.engineeringwithspringboot.topk.counter.consume.Deltas;
import com.engineeringwithspringboot.topk.counter.window.Bounds;
import com.engineeringwithspringboot.topk.counter.window.Window;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 8: how the hour, day, month and all-time counts are kept on a shard, and read back as a top K. */
public interface WindowLayout {

    /** Adds a flush's views, inside its transaction; returns the rows written. */
    int write(JdbcClient db, Deltas deltas);

    /** The shard's top K of a tumbling window, or all time. */
    Query top(Window window, Bounds bounds, int k);

    /** Brings derived tables up to {@code now} before a read (8b refreshes its continuous aggregates). */
    default void prepare(JdbcClient db, Instant now) {
    }
}
