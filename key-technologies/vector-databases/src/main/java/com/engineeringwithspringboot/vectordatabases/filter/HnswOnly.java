package com.engineeringwithspringboot.vectordatabases.filter;

import org.springframework.stereotype.Component;

/**
 * ❌ The vector index is the only index. Postgres walks the HNSW graph outward from the query and drops every
 * neighbour from another seller (post-filtering). When the seller's items are nowhere near the query, pgvector 1.0's
 * iterative scan keeps walking until {@code hnsw.max_scan_tuples} (20,000) and gives up: fewer than k rows, often
 * none, after reading more pages than a sequential scan.
 */
@Component("hnsw-only")
class HnswOnly implements FilteredSearch {

    @Override
    public String table() {
        return "points";
    }

    @Override
    public void build() {
    }
}
