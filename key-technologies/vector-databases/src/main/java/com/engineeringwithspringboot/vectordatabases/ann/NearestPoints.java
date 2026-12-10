package com.engineeringwithspringboot.vectordatabases.ann;

import com.engineeringwithspringboot.vectordatabases.db.Query;

/** Episode 2: the k nearest points to a query vector. Both strategies run the same SQL, on different tables. */
public interface NearestPoints {

    String table();

    default Query nearest(String vector, int k) {
        return Query.of("SELECT id FROM %s ORDER BY embedding <=> ?::vector LIMIT ?".formatted(table()), vector, k);
    }
}
