package com.engineeringwithspringboot.vectordatabases.ann;

import org.springframework.stereotype.Component;

/**
 * An HNSW graph (V3__hnsw.sql): start at the sparse top layer, walk greedily towards the query, drop a layer, repeat;
 * at the bottom, explore the neighbourhood with a candidate list of {@code hnsw.ef_search} (40). It reads a few hundred
 * pages instead of the whole table, and may miss a true neighbour now and then.
 */
@Component("hnsw")
class Hnsw implements NearestPoints {

    @Override
    public String table() {
        return "points";
    }
}
