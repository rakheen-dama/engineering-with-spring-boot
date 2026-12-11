package com.engineeringwithspringboot.consistenthashing.nodes;

/**
 * What one node reports: keys held ({@code DBSIZE}), cache hits and misses since its stats were last reset.
 * A node that does not answer is reported with {@code up = false} and zero counts.
 */
public record NodeStats(String node, boolean up, long keys, long hits, long misses) {

    static NodeStats unavailable(String node) {
        return new NodeStats(node, false, 0, 0, 0);
    }
}
