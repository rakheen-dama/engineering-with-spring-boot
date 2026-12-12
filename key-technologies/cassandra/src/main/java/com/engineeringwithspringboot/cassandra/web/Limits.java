package com.engineeringwithspringboot.cassandra.web;

/** Page sizes from a request. Cassandra refuses {@code LIMIT 0}; this says so as a 400 instead of a 500. */
public final class Limits {

    public static final int MAX = 1_000;

    public static int page(int limit) {
        if (limit < 1 || limit > MAX) throw new IllegalArgumentException("limit must be 1-" + MAX + ", not " + limit);
        return limit;
    }

    private Limits() {
    }
}
