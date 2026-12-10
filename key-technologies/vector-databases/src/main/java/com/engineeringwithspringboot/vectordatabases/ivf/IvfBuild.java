package com.engineeringwithspringboot.vectordatabases.ivf;

import com.engineeringwithspringboot.vectordatabases.db.Query;

/**
 * Episode 4: an IVFFlat index over a copy of the points. IVF runs k-means on the rows to find {@code lists}
 * centroids, files every vector under its nearest centroid, and at query time scans only the {@code probes} lists
 * nearest the query (pgvector 1.0's default: sqrt(lists), here 10 of 100). The strategies differ in one thing: when the
 * index is built.
 */
public interface IvfBuild {

    /** rows / 1000, pgvector's starting point for up to a million rows. */
    int LISTS = 100;

    String table();

    /** Drops and rebuilds the table and its index from {@code points}. */
    void build();

    default String index() {
        return table() + "_embedding_ivf";
    }

    default Query nearest(String vector, int k) {
        return Query.of("SELECT id FROM %s ORDER BY embedding <=> ?::vector LIMIT ?".formatted(table()), vector, k);
    }
}
