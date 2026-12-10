package com.engineeringwithspringboot.vectordatabases.qdrant;

import org.springframework.stereotype.Component;

/**
 * ❌ The payload is stored but not indexed. Unlike episode 5's pgvector, Qdrant still answers correctly: it filters
 * inside the engine instead of after the graph walk. But to know which points belong to seller 387 it reads the
 * payload of every point in the collection from storage, on every query. Qdrant reports those bytes
 * ({@code payload_io_read}); they grow with the collection, not with the answer.
 */
@Component("qdrant-unindexed-filter")
class QdrantUnindexedFilter implements SellerSearch {

    @Override
    public String collection() {
        return "points_unindexed";
    }

    @Override
    public boolean indexSeller() {
        return false;
    }
}
