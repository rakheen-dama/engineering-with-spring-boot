package com.engineeringwithspringboot.vectordatabases.filter;

import com.engineeringwithspringboot.vectordatabases.db.Query;

/**
 * Episode 5: the k nearest points that one seller sells. Each seller has 100 points, all in one cluster: a shop sells
 * one kind of thing. The shopper's query can come from anywhere.
 */
public interface FilteredSearch {

    String table();

    /** Creates the strategy's table and indexes, if it has its own. */
    void build();

    default Query nearest(String vector, int seller, int k) {
        return Query.of("SELECT id FROM %s WHERE seller = ? ORDER BY embedding <=> ?::vector LIMIT ?".formatted(table()),
                seller, vector, k);
    }
}
