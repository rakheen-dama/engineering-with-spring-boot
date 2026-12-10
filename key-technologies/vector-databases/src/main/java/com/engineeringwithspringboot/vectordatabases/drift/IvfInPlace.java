package com.engineeringwithspringboot.vectordatabases.drift;

import com.engineeringwithspringboot.vectordatabases.db.Query;
import com.engineeringwithspringboot.vectordatabases.points.Tables;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * ❌ Insert the new arrivals into the indexed table. Postgres accepts them at once, but IVF can only file each one
 * under the nearest of the 90 centroids it learned before they existed. A new kind of item is split across several
 * old lists, and a query for it probes the 9 nearest lists and misses part of it. Nothing reports this: recall decays
 * quietly until someone rebuilds.
 */
@Component("ivf-in-place")
class IvfInPlace implements Ingest {

    static final String TABLE = "points_growing";

    private final JdbcClient jdbc;
    private final Tables tables;

    IvfInPlace(JdbcClient jdbc, Tables tables) {
        this.jdbc = jdbc;
        this.tables = tables;
    }

    @Override
    public void reset() {
        tables.recreate(TABLE);
        jdbc.sql("INSERT INTO points_growing SELECT * FROM points WHERE cluster < ?").param(NEW_CLUSTERS_FROM).update();
        jdbc.sql("CREATE INDEX points_growing_embedding_ivf ON points_growing USING ivfflat (embedding vector_cosine_ops) WITH (lists = %d)"
                .formatted(LISTS)).update();
        tables.analyze(TABLE);
    }

    @Override
    public void addNewArrivals() {
        jdbc.sql("INSERT INTO points_growing SELECT * FROM points WHERE cluster >= ?").param(NEW_CLUSTERS_FROM).update();
        tables.analyze(TABLE);
    }

    @Override
    public void compact() {
        // Runs k-means again on everything, without blocking reads or writes. Cannot run inside a transaction.
        jdbc.sql("REINDEX INDEX CONCURRENTLY points_growing_embedding_ivf").update();
    }

    @Override
    public Query nearest(String vector, int k) {
        return Query.of("SELECT id FROM points_growing ORDER BY embedding <=> ?::vector LIMIT ?", vector, k);
    }
}
