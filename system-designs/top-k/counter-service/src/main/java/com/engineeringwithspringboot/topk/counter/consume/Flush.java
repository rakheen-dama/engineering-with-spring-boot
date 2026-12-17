package com.engineeringwithspringboot.topk.counter.consume;

import java.util.Map;

/**
 * One write: views to add on one shard, kept apart by request copy (episode 11), and the position each of the
 * shard's partitions reaches once they are in.
 */
public final class Flush {

    private final int shard;
    private final Map<Copy, Deltas> byCopy;
    private final Map<Integer, Long> offsets;
    private final Deltas deltas = new Deltas();

    /**
     * @param byCopy  the views, by the request copy they came in (in the order first seen)
     * @param offsets partition → the next offset to read (the last view's offset + 1)
     */
    public Flush(int shard, Map<Copy, Deltas> byCopy, Map<Integer, Long> offsets) {
        this.shard = shard;
        this.byCopy = byCopy;
        this.offsets = offsets;
        byCopy.values().forEach(deltas::addAll);
    }

    public int shard() {
        return shard;
    }

    /** Every view of the flush, whichever copy it came in. */
    public Deltas deltas() {
        return deltas;
    }

    public Map<Copy, Deltas> byCopy() {
        return byCopy;
    }

    public Map<Integer, Long> offsets() {
        return offsets;
    }
}
