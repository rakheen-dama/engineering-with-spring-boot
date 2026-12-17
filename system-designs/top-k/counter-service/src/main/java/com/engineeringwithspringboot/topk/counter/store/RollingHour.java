package com.engineeringwithspringboot.topk.counter.store;

import com.engineeringwithspringboot.topk.counter.consume.Deltas;
import com.engineeringwithspringboot.topk.counter.window.Bounds;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 9: the last 60 minutes, sliding by the minute. */
public interface RollingHour {

    /** Adds a flush's views, inside its transaction (before anything else it writes); returns the rows written. */
    int write(JdbcClient db, Deltas deltas);

    /** Brings the window up to {@code now} before a read; runs in its own transaction. */
    default void prepare(JdbcClient db, Instant now) {
    }

    /** The shard's top K of the rolling hour. */
    Query top(Bounds rolling, int k);

    /**
     * Reads the top K of exactly {@code rolling}, in the same transaction as the {@link #prepare} that brought the
     * window there (so nothing slides it in between).
     */
    default List<com.engineeringwithspringboot.topk.counter.window.Ranked> read(JdbcClient db, Bounds rolling, int k) {
        return top(rolling, k).ranked(db);
    }

    /** Every read a refresh of the window makes, for EXPLAIN: by default just the top K. */
    default List<Query> reads(Bounds rolling, int k) {
        return List.of(top(rolling, k));
    }
}
