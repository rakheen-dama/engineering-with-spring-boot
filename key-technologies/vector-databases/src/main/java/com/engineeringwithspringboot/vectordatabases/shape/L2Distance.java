package com.engineeringwithspringboot.vectordatabases.shape;

import com.engineeringwithspringboot.vectordatabases.db.Query;
import org.springframework.stereotype.Component;

/**
 * ❌ Euclidean distance ({@code <->}), the operator most examples start with. On unit vectors it ranks exactly like
 * cosine distance, but the index was built with {@code vector_cosine_ops}: it only answers {@code <=>}. An index per
 * distance function, or the matching operator.
 */
@Component("l2-distance")
class L2Distance implements QueryShape {

    @Override
    public Query nearest(String vector, int k) {
        return Query.of("SELECT id FROM points ORDER BY embedding <-> ?::vector LIMIT ?", vector, k);
    }
}
