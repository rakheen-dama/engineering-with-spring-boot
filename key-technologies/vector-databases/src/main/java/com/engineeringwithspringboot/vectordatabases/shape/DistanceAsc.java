package com.engineeringwithspringboot.vectordatabases.shape;

import com.engineeringwithspringboot.vectordatabases.db.Query;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import org.springframework.stereotype.Component;

/** The operator the index was built for, ascending, with a LIMIT: the shape the HNSW index scan answers. */
@Component("distance-asc")
class DistanceAsc implements QueryShape {

    @Override
    public Query nearest(String vector, int k) {
        return Query.of("SELECT id FROM points ORDER BY embedding <=> ?::vector LIMIT ?", vector, k)
                .with("hnsw.ef_search", Integer.toString(Points.HNSW_EF_SEARCH));
    }
}
