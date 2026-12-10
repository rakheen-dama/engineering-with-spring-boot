package com.engineeringwithspringboot.vectordatabases.qdrant;

import org.springframework.stereotype.Component;

/**
 * A payload index on {@code seller}, created before the points: an in-memory map from seller to point ids. Qdrant's
 * query planner reads the seller's 100 ids from it, sees that few, and compares all 100 vectors: exact, with no payload
 * read from storage. For a filter that matches many points it walks the HNSW graph instead, and a graph built after the
 * index has extra links between points with the same seller (Qdrant's filterable HNSW), so a filtered walk does not
 * strand the way episode 5's did.
 */
@Component("qdrant-payload-index")
class QdrantPayloadIndex implements SellerSearch {

    @Override
    public String collection() {
        return "points_by_seller";
    }

    @Override
    public boolean indexSeller() {
        return true;
    }
}
