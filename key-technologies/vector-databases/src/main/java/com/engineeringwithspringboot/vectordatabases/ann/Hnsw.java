package com.engineeringwithspringboot.vectordatabases.ann;

import com.engineeringwithspringboot.vectordatabases.db.Query;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import org.springframework.stereotype.Component;

/**
 * An HNSW graph (V3__hnsw.sql): start at the sparse top layer, walk greedily towards the query, drop a layer, repeat;
 * at the bottom, explore the neighbourhood with a candidate list of {@code hnsw.ef_search} ({@link
 * Points#HNSW_EF_SEARCH}, not pgvector's default 40: see there). It reads about a thousand pages instead of the whole
 * table, and may miss a true neighbour now and then.
 */
@Component("hnsw")
class Hnsw implements NearestPoints {

    @Override
    public String table() {
        return "points";
    }

    @Override
    public Query nearest(String vector, int k) {
        return NearestPoints.super.nearest(vector, k).with("hnsw.ef_search", Integer.toString(Points.HNSW_EF_SEARCH));
    }
}
