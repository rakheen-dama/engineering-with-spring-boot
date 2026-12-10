package com.engineeringwithspringboot.vectordatabases.ann;

import org.springframework.stereotype.Component;

/**
 * ❌ No vector index: Postgres computes the distance to all 100,000 rows and keeps the 10 smallest. Always the right
 * answer, at O(n) per query: every page of the table, for every search.
 */
@Component("exact")
class Exact implements NearestPoints {

    @Override
    public String table() {
        return "points_flat";
    }
}
