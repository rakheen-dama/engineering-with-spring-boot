package com.engineeringwithspringboot.topk.counter.store;

import com.engineeringwithspringboot.topk.counter.consume.Flush;
import com.engineeringwithspringboot.topk.counter.window.Ranked;
import com.engineeringwithspringboot.topk.counter.window.Window;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Where the counts live: the shard databases (exact) or, in episode 10, sketches in Redis. */
public interface Counts {

    /**
     * Adds a flush's views; with offsets stored here, records the flush's positions in the same transaction (or
     * script). Returns the rows (or keys) written.
     */
    long write(Flush flush);

    /** The stored next offset of each partition that has one. */
    Map<Integer, Long> positions(Collection<Integer> partitions);

    /** Brings derived state up to {@code now} (the slide, continuous aggregates) before reads. */
    void prepare(Instant now);

    /** The windows this store can answer. */
    List<Window> windows();

    /** A window's top K at {@code now}, merged across shards. */
    List<Ranked> top(Window window, Instant now, int k);

    /** What computing that top K reads: each query under EXPLAIN ANALYZE, per shard (exact counts only). */
    List<Explained> explain(Window window, Instant now, int k);

    /**
     * One query on one shard: the rows its scans read (rows returned plus rows a filter dropped), and its plan in
     * short (each node, with the index or relation it reads and its actual rows).
     */
    record Explained(int shard, String sql, long rowsRead, String plan) {
    }
}
