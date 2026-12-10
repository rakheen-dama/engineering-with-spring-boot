package com.engineeringwithspringboot.vectordatabases.dedup;

import com.engineeringwithspringboot.vectordatabases.db.Query;
import org.springframework.stereotype.Component;

/**
 * ❌ The natural SQL: the distance limit in the WHERE clause. The HNSW scan hands rows over nearest first, and the
 * filter drops everything past the limit; but the scan doesn't know the filter is about distance, so when fewer than
 * k rows are close enough it keeps walking the graph (pgvector 1.0's iterative scan) until
 * {@code hnsw.max_scan_tuples}: 20,000 rows to confirm there is no duplicate.
 */
@Component("threshold-in-where")
class ThresholdInWhere implements NearDuplicates {

    @Override
    public Query within(String vector, double maxDistance, int k) {
        return Query.of("""
                SELECT id FROM points
                WHERE embedding <=> ?::vector < ?
                ORDER BY embedding <=> ?::vector
                LIMIT ?""", vector, maxDistance, vector, k);
    }
}
