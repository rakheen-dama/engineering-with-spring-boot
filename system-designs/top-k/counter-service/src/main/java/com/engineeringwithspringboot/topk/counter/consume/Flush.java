package com.engineeringwithspringboot.topk.counter.consume;

import java.util.Map;

/**
 * One write: views to add on one shard, and the position each of the shard's partitions reaches once they are in.
 *
 * @param offsets partition → the next offset to read (the last view's offset + 1)
 */
public record Flush(int shard, Deltas deltas, Map<Integer, Long> offsets) {
}
