package com.engineeringwithspringboot.consistenthashing.nodes;

/** What one node reports: keys held ({@code DBSIZE}), cache hits and misses since its stats were last reset. */
public record NodeStats(String node, long keys, long hits, long misses) {
}
